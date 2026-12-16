
package com.ali.jobmate

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.net.Uri
import android.media.AudioAttributes
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.io.File
import java.io.FileOutputStream
import com.googlecode.tesseract.android.TessBaseAPI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class NoticeWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    companion object {
        private const val WORK_NAME = "ali_job_notice_monitor"
        private const val CHANNEL_BASE_ID = "ali_job_notices"
        private const val TAG = "AliJobTracker"

        fun currentChannelId(context: Context): String {
            val prefs = AppSecurePreferences.get(context)
            val sound = prefs.getString("notice_sound_uri", "") ?: ""
            val vibration = prefs.getBoolean("notice_vibration_enabled", true)
            val alarmMode = prefs.getBoolean("notice_silent_override", false)
            val policyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.isNotificationPolicyAccessGranted
            } else false
            return CHANNEL_BASE_ID + "_" + (sound + "|" + vibration + "|" + alarmMode + "|" + policyGranted).hashCode().toUInt().toString(16)
        }

        fun createNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val prefs = AppSecurePreferences.get(context)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val soundString = prefs.getString("notice_sound_uri", null)
            val defaultSound = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            val soundUri = soundString?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: defaultSound
            val vibration = prefs.getBoolean("notice_vibration_enabled", true)
            val alarmMode = prefs.getBoolean("notice_silent_override", false)
            val policyGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) manager.isNotificationPolicyAccessGranted else false
            val attributes = AudioAttributes.Builder()
                .setUsage(if (alarmMode) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val english = prefs.getString("app_language", "bn") == "en"
            val channel = NotificationChannel(
                currentChannelId(context),
                if (english) "Ali Jobmate Alerts" else "Ali Jobmate-এর সতর্কবার্তা",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = if (english) "Job exam, result and notice notifications" else "চাকরির পরীক্ষা, ফলাফল ও নোটিশের নোটিফিকেশন"
                setSound(soundUri, attributes)
                enableVibration(vibration)
                if (vibration) vibrationPattern = longArrayOf(0, 250, 120, 250)
                setBypassDnd(alarmMode && policyGranted)
            }
            manager.createNotificationChannel(channel)
        }

        fun schedule(context: Context, minutes: Long = 15) {
            val interval = minutes.coerceAtLeast(15)

            // Run even without internet so local exam/deadline reminders still fire.
            // Website notice checks will resume when connectivity returns.
            val request =
                PeriodicWorkRequestBuilder<NoticeWorker>(
                    interval,
                    TimeUnit.MINUTES
                ).build()

            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
        }

        // Run a check immediately when the app starts or a job is saved.
        fun checkNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<NoticeWorker>().build()

            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "${WORK_NAME}_immediate",
                    ExistingWorkPolicy.REPLACE,
                    request
                )
        }
    }

    private val prefs by lazy {
        AppSecurePreferences.get(applicationContext)
    }

    private fun hasValidatedInternet(): Boolean {
        return try {
            val manager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            false
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private data class FoundNotice(
        val title: String,
        val url: String,
        val publishedDate: String,
        val type: String,
        val organization: String,
        val post: String,
        val message: String,
        val isFinalResult: Boolean
    )

    // Refresh public job circular cache in the background; this does not post notifications.
    private fun refreshJobCircularCacheIfDue() {
        val lastSync = prefs.getLong("last_circular_sync_time", 0L)
        if (System.currentTimeMillis() - lastSync < 15 * 60 * 1000L) return
        val items = JSONArray()
        val seen = mutableSetOf<String>()

        fun normalizeDigits(value: String): String {
            val bn = "০১২৩৪৫৬৭৮৯"
            val en = "0123456789"
            return buildString {
                value.forEach { ch ->
                    val index = bn.indexOf(ch)
                    append(if (index >= 0) en[index] else ch)
                }
            }
        }
        fun parseDate(value: String): Date? {
            val normalized = normalizeDigits(value)
            val datePart = Regex("""(?i)(\d{1,4}[-/. ]\d{1,2}[-/. ]\d{2,4}|\d{1,2}[- ]+[A-Za-z]+[- ]+\d{4}|\d{1,2}\s+[A-Za-z]+\s+\d{4}|[A-Za-z]+\s+\d{1,2},?\s+\d{4})""")
                .find(normalized)?.value ?: return null
            val formats = listOf("dd-MM-yyyy", "d-M-yyyy", "dd/MM/yyyy", "d/M/yyyy",
                "yyyy-MM-dd", "yyyy/MM/dd", "dd.MM.yyyy", "d.M.yyyy",
                "d MMM yyyy", "dd MMM yyyy", "d-MMM-yyyy", "dd-MMM-yyyy", "d-MMMM-yyyy", "dd-MMMM-yyyy", "MMM d, yyyy", "MMMM d, yyyy")
            return formats.firstNotNullOfOrNull { pattern ->
                try { SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(datePart) }
                catch (_: Exception) { null }
            }
        }
        fun add(source: String, title: String, published: String, deadline: String, url: String) {
            val publishDate = parseDate(published) ?: return
            val deadlineDate = parseDate(deadline) ?: return
            val calendar = java.util.Calendar.getInstance()
            val earliest = (calendar.clone() as java.util.Calendar).apply {
                add(java.util.Calendar.DAY_OF_YEAR, -30)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.time
            val today = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.time
            if (deadlineDate.before(today) || publishDate.after(today) ||
                (!source.equals("Teletalk", ignoreCase = true) && publishDate.before(earliest))) return
            val cleanUrl = url.trim()
            val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
            val host = try { URL(cleanUrl).host.lowercase(Locale.ROOT) } catch (_: Exception) { "" }
            if (cleanTitle.length < 4 || host != "vas.teletalk.com.bd" && !host.endsWith(".teletalk.com.bd") || !seen.add(cleanUrl)) return
            items.put(JSONObject().apply {
                put("source", source)
                put("title", cleanTitle.take(180))
                put("publishedDate", published.trim())
                put("applyDeadline", deadline.trim())
                put("details", "")
                put("url", cleanUrl)
            })
        }
        try {
            val doc = Jsoup.connect("https://vas.teletalk.com.bd/clientLivejobs.php")
                .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
                .timeout(20000).get()
            for (row in doc.select("table tr")) {
                val cells = row.select("th,td")
                if (cells.size < 6) continue
                val status = cells.getOrNull(5)?.text()?.trim().orEmpty()
                if (!status.equals("Live", ignoreCase = true)) continue
                val organization = cells.getOrNull(1)?.text().orEmpty()
                val shortName = cells.getOrNull(2)?.text().orEmpty()
                val title = if (shortName.isNotBlank()) "$organization ($shortName)" else organization
                add("Teletalk", title, cells.getOrNull(3)?.text().orEmpty(),
                    cells.getOrNull(4)?.text().orEmpty(),
                    row.select("a[href]").lastOrNull()?.absUrl("href").orEmpty())
            }
        } catch (e: Exception) { Log.w(TAG, "Teletalk circular refresh failed", e) }

        // Keep the background cache limited to official Teletalk live vacancies.

        if (items.length() > 0) {
            // Merge the Teletalk background feed into the broader official-source cache.
            // Do not erase circulars collected by the foreground multi-source fetcher.
            val merged = JSONArray()
            val byUrl = linkedMapOf<String, JSONObject>()
            val previous = try { JSONArray(prefs.getString("job_circulars_cache", "[]")) } catch (_: Exception) { JSONArray() }
            for (index in 0 until previous.length()) {
                val oldItem = previous.optJSONObject(index) ?: continue
                val oldUrl = oldItem.optString("url").trim()
                if (oldUrl.isNotBlank()) byUrl[oldUrl] = oldItem
            }
            for (index in 0 until items.length()) {
                val freshItem = items.optJSONObject(index) ?: continue
                val freshUrl = freshItem.optString("url").trim()
                if (freshUrl.isNotBlank()) byUrl[freshUrl] = freshItem
            }
            byUrl.values.forEach { merged.put(it) }
            prefs.edit().putString("job_circulars_cache", merged.toString())
                .putLong("last_circular_sync_time", System.currentTimeMillis()).apply()
        }
        Log.i(TAG, "Official Teletalk circular refresh completed: " + items.length() + " active circulars")
    }

    // --------------------------------------------------
    // MAIN WORKER
    // --------------------------------------------------

    override fun doWork(): Result {
        return try {
            if (hasValidatedInternet()) refreshJobCircularCacheIfDue()
            // Job applications and notice history are always local-only.
            // Firebase is reserved for profile, education, photo and signature.
            val applications = readLocalArray("applications")
                .map { it.toMutableMap() }.toMutableList()
            val existingNotifications = readLocalArray("notifications").toMutableList()
            checkUpcomingReminders(applications, existingNotifications)
            // Retry alerts that were discovered while Android notification
            // permission was denied or the notification service was unavailable.
            deliverPendingNotifications(existingNotifications)

            // Local reminders are handled above even offline; skip web crawling
            // until a validated internet connection is available.
            if (!hasValidatedInternet()) return Result.success()

            val knownKeys = mutableSetOf<String>()
            val legacyKeys = mutableSetOf<String>()

            for (item in existingNotifications) {
                val url = item["url"]?.toString().orEmpty()
                val type = item["type"]?.toString() ?: "NOTICE"
                val applicationId = item["applicationId"]?.toString().orEmpty()
                if (url.isBlank()) continue

                if (applicationId.isNotBlank()) {
                    knownKeys.add("$applicationId|$url|$type")
                } else {
                    val oldOrganization = item["organization"]?.toString().orEmpty()
                    val oldPost = item["post"]?.toString().orEmpty()
                    if (oldOrganization.isNotBlank() && oldPost.isNotBlank()) {
                        legacyKeys.add("$oldOrganization|$oldPost|$url|$type")
                    }
                }
            }

            val newNotifications =
                mutableListOf<MutableMap<String, Any>>()
            var applicationsChanged = false

            for (job in applications) {
                if (job["trackingClosed"]?.toString().equals("true", true)) continue
                val organization =
                    job["organization"]?.toString()?.trim() ?: ""

                val post =
                    job["post"]?.toString()?.trim() ?: ""

                val roll =
                    job["roll"]?.toString()?.trim() ?: ""

                val applicationDate =
                    job["applicationDate"]?.toString()?.trim() ?: ""

                val officialUrl =
                    job["url"]?.toString()?.trim() ?: ""

                val customNoticeUrl =
                    job["noticeUrl"]?.toString()?.trim() ?: ""
                val applicationId = job["applicationId"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: (job["createdAt"]?.toString() + "|" + organization + "|" + post + "|" + officialUrl).also {
                        job["applicationId"] = it
                        applicationsChanged = true
                    }

                if (
                    organization.isBlank() ||
                    post.isBlank() ||
                    applicationDate.isBlank()
                ) {
                    continue
                }

                val appliedDate = parseDate(applicationDate)
                    ?: continue

                val sources = linkedSetOf<String>()

                // Prefer the institution-specific notice page supplied by the user.
                if (isSafeHttpUrl(customNoticeUrl)) sources.add(customNoticeUrl)
                if (isSafeHttpUrl(officialUrl)) sources.add(officialUrl)

                for (source in sources) {
                    val notices = scanSource(
                        source = source,
                        organization = organization,
                        post = post,
                        roll = roll,
                        applicationDate = appliedDate,
                        requireOrganization = true
                    )

                    for (notice in notices) {
                        val key = "$applicationId|${notice.url}|${notice.type}"
                        val legacyKey = "$organization|$post|${notice.url}|${notice.type}"
                        val alreadyKnown = knownKeys.contains(key) || legacyKeys.contains(legacyKey)

                        if (!alreadyKnown) {
                            knownKeys.add(key)
                            val notification =
                                mutableMapOf<String, Any>(
                                    "title" to notice.title,
                                    "message" to notice.message,
                                    "url" to notice.url,
                                    "type" to notice.type,
                                    "applicationId" to applicationId,
                                    "finalResult" to notice.isFinalResult,
                                    "date" to today(),
                                    "publishedDate" to notice.publishedDate,
                                    "organization" to notice.organization,
                                    "post" to notice.post,
                                    "roll" to roll,
                                    "read" to "false"
                                )
                            newNotifications.add(notification)
                        }

                        // Close tracking even when this final-result URL was
                        // already recorded by an earlier scan/version.
                        if (notice.isFinalResult) {
                            job["trackingClosed"] = true
                            job["finalResultAt"] = notice.publishedDate
                            job["resultStatus"] = "Final Result Published"
                            applicationsChanged = true
                            break
                        }
                    }
                    if (job["trackingClosed"]?.toString().equals("true", true)) break
                }
            }

            if (newNotifications.isNotEmpty() || applicationsChanged) {
                newNotifications.sortByDescending {
                    it["publishedDate"]?.toString() ?: ""
                }

                val combined =
                    mutableListOf<Map<String, Any>>()

                // Deliver immediately when possible. Keep undelivered notices
                // locally marked pending so granting permission later does not lose them.
                for (notification in newNotifications) {
                    val delivered = sendNotification(
                        title = notification["title"].toString(),
                        message = notification["message"].toString(),
                        url = notification["url"].toString()
                    )
                    if (delivered) notification["delivered"] = "true"
                    else notification["pendingDelivery"] = "true"
                }

                combined.addAll(newNotifications)
                combined.addAll(existingNotifications)

                // Persist worker results only in local storage.
                saveLocalArray("notifications", combined)
                if (applicationsChanged) saveLocalArray("applications", applications)
            }

            if (applicationsChanged && newNotifications.isEmpty()) {
                // Keep the local copy in sync on this device.
                saveLocalArray("applications", applications)
            }

            Result.success()

        } catch (e: Exception) {
            Log.e(TAG, "Notice monitoring failed", e)

            if (runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.failure()
            }
        } finally {
            // Save the time after this check attempt has completed.
            prefs.edit()
                .putLong("last_notice_check_time", System.currentTimeMillis())
                .apply()
        }
    }

    // --------------------------------------------------
    // LOCAL STORAGE FOR GUEST MODE
    // --------------------------------------------------

    private fun readLocalArray(
        key: String
    ): List<Map<String, Any>> {
        return try {
            val array = JSONArray(
                prefs.getString(key, "[]")
            )

            val result =
                mutableListOf<Map<String, Any>>()

            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                result.add(jsonToMap(obj))
            }

            result
        } catch (e: Exception) {
            Log.e(TAG, "Local data read failed: $key", e)
            emptyList()
        }
    }

    private fun saveLocalArray(
        key: String,
        items: List<Map<String, Any>>
    ) {
        val array = JSONArray()

        for (item in items) {
            val obj = JSONObject()

            for ((name, value) in item) {
                obj.put(name, value)
            }

            array.put(obj)
        }

        prefs.edit()
            .putString(key, array.toString())
            .apply()
    }

    private fun jsonToMap(
        obj: JSONObject
    ): Map<String, Any> {
        val result = mutableMapOf<String, Any>()

        val keys = obj.keys()

        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)

            if (value != null && value != JSONObject.NULL) {
                result[key] = value.toString()
            }
        }

        return result
    }

    private fun deliverPendingNotifications(
        notifications: MutableList<Map<String, Any>>
    ) {
        var changed = false
        for (index in notifications.indices) {
            val item = notifications[index]
            if (item["pendingDelivery"]?.toString() != "true") continue
            val delivered = sendNotification(
                title = item["title"]?.toString().orEmpty(),
                message = item["message"]?.toString().orEmpty(),
                url = item["url"]?.toString().orEmpty()
            )
            if (delivered) {
                val updated = item.toMutableMap()
                updated.remove("pendingDelivery")
                updated["delivered"] = "true"
                notifications[index] = updated
                changed = true
            }
        }
        if (changed) saveLocalArray("notifications", notifications)
    }

    // --------------------------------------------------
    // LOCAL APPLICATION & CIRCULAR REMINDERS
    // --------------------------------------------------

    private fun checkUpcomingReminders(
        applications: List<MutableMap<String, Any>>,
        existingNotifications: MutableList<Map<String, Any>>
    ) {
        val todayCalendar = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val sentKeys = (prefs.getStringSet("sent_reminder_keys", emptySet()) ?: emptySet()).toMutableSet()
        val newReminderRows = mutableListOf<Map<String, Any>>()

        fun daysUntil(rawDate: String): Int? {
            val date = JobCircularFilters.parseCircularDate(rawDate)
                ?: parseDate(rawDate)
                ?: parseDateFromText(rawDate)
                ?: return null
            val target = java.util.Calendar.getInstance().apply {
                time = date
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            return ((target.timeInMillis - todayCalendar.timeInMillis) / 86_400_000L).toInt()
        }

        fun remind(keyBase: String, title: String, message: String, url: String, days: Int, organization: String, post: String) {
            if (days !in listOf(7, 3, 1, 0)) return
            val key = keyBase + "|" + days
            if (key in sentKeys) return
            val label = when (days) {
                7 -> "৭ দিন বাকি"
                3 -> "৩ দিন বাকি"
                1 -> "আগামীকাল"
                else -> "আজ"
            }
            val fullMessage = message + " — " + label
            if (!sendNotification(title, fullMessage, url, key.hashCode())) return
            sentKeys.add(key)
            newReminderRows.add(
                mapOf(
                    "title" to title,
                    "message" to fullMessage,
                    "url" to url,
                    "type" to "REMINDER",
                    "applicationId" to keyBase,
                    "date" to today(),
                    "organization" to organization,
                    "post" to post,
                    "read" to "false"
                )
            )
        }

        for (job in applications) {
            if (job["trackingClosed"]?.toString().equals("true", true)) continue
            val organization = job["organization"]?.toString().orEmpty()
            val post = job["post"]?.toString().orEmpty()
            val examDate = job["examDate"]?.toString().orEmpty()
            val url = job["noticeUrl"]?.toString()?.takeIf { isSafeHttpUrl(it) }
                ?: job["url"]?.toString()?.takeIf { isSafeHttpUrl(it) }
                ?: "https://teletalk.com.bd"
            val days = daysUntil(examDate)
            if (days != null && days in 0..7) {
                remind(
                    "exam|" + (job["applicationId"] ?: organization + "|" + post) + "|" + examDate,
                    "পরীক্ষার Reminder: " + post,
                    organization + " প্রতিষ্ঠানের " + post + " পদের পরীক্ষা",
                    url,
                    days,
                    organization,
                    post
                )
            }

            val paymentDeadline = job["paymentDeadline"]?.toString().orEmpty()
            val paymentDays = daysUntil(paymentDeadline)
            if (paymentDays != null && paymentDays in 0..7) {
                remind(
                    "payment|" + (job["applicationId"] ?: organization + "|" + post) + "|" + paymentDeadline,
                    "ফি জমার শেষ সময়: " + post,
                    organization + " প্রতিষ্ঠানের " + post + " পদের আবেদন ফি জমা দিন।",
                    url,
                    paymentDays,
                    organization,
                    post
                )
            }
        }

        val circulars = try { JSONArray(prefs.getString("job_circulars_cache", "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until circulars.length()) {
            val item = circulars.optJSONObject(i) ?: continue
            val deadline = item.optString("applyDeadline")
            val days = daysUntil(deadline) ?: continue
            if (days !in 0..7) continue
            val title = item.optString("title").ifBlank { "চাকরির আবেদন" }
            val url = item.optString("url").takeIf { isSafeHttpUrl(it) } ?: "https://teletalk.com.bd"
            remind(
                "deadline|" + url + "|" + deadline,
                "আবেদনের শেষ সময়: " + title,
                "চাকরির আবেদনের শেষ তারিখ " + deadline,
                url,
                days,
                item.optString("source"),
                title
            )
        }

        if (newReminderRows.isNotEmpty()) {
            existingNotifications.addAll(0, newReminderRows)
            saveLocalArray("notifications", existingNotifications)
        }
        prefs.edit().putStringSet("sent_reminder_keys", sentKeys).apply()
    }

    // --------------------------------------------------
    // WEBSITE SCANNING
    // --------------------------------------------------

    private fun scanSource(
        source: String,
        organization: String,
        post: String,
        roll: String,
        applicationDate: Date,
        requireOrganization: Boolean
    ): List<FoundNotice> {

        val found = mutableListOf<FoundNotice>()
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()

        queue.add(source)

        val originalHost = try {
            URL(source).host.lowercase(Locale.ROOT)
        } catch (e: Exception) {
            return emptyList()
        }

        val keywords = listOf(
            "notice", "circular", "recruitment", "result", "exam", "admit",
            "written", "viva", "teacher", "view", "download", "pdf",
            "archive", "pagination", "page=", "next", "previous", "পরবর্তী", "পূর্ববর্তী",
            "নোটিশ", "নিয়োগ", "শিক্ষক", "সহকারী", "পরীক্ষা", "ফলাফল", "রেজাল্ট",
            "প্রকাশ", "প্রিলি", "প্রিলিমিনারি", "প্রবেশপত্র", "মৌখিক", "ভাইভা",
            "লিখিত", "দেখুন", "ডাউনলোড", "আর্কাইভ", "পুরাতন"
        )

        val allowedHosts = mutableSetOf(originalHost)
        val maxPages = 30
        var scannedPages = 0

        while (
            queue.isNotEmpty() &&
            scannedPages < maxPages
        ) {
            val pageUrl = queue.removeFirst()

            if (!visited.add(pageUrl)) {
                continue
            }

            if (!isSafeHttpUrl(pageUrl)) {
                continue
            }

            val pageHost = try {
                URL(pageUrl).host.lowercase(Locale.ROOT)
            } catch (e: Exception) {
                continue
            }

            if (pageHost !in allowedHosts) {
                continue
            }

            val document = fetchPage(pageUrl) ?: continue
            val finalHost = try {
                URL(document.location()).host.lowercase(Locale.ROOT)
            } catch (_: Exception) {
                pageHost
            }
            // Official government portals may redirect to a portal.gov.bd host.
            allowedHosts.add(finalHost)
            scannedPages++

            val pageText = document.body().text().replace(Regex("\\s+"), " ").trim()
            val pagePublishedDate = extractPublishedDate(document)
            val normalizedOrganization = normalize(organization)

            fun organizationMatches(text: String): Boolean {
                if (!requireOrganization) return true
                if (normalizedOrganization.isBlank()) return false
                // The institution name may be in the page header rather than repeated
                // in every notice row. Accept an exact institution match from either
                // the current official page or this individual row.
                return normalize(text).contains(normalizedOrganization) ||
                    normalize(pageText).contains(normalizedOrganization)
            }

            fun addMatchedNotice(titleText: String, contextText: String, targetUrl: String, date: Date?) {
                val publishedDate = date ?: pagePublishedDate ?: return
                if (publishedDate.before(applicationDate)) return
                if (!organizationMatches(contextText)) return
                // The post name and the recruitment stage are often split between
                // the row heading and its context (e.g. heading says "Written result"
                // while the row text identifies the post). Match the combined row,
                // not just the clickable label. Keep the post phrase requirement strict.
                val heading = titleText.trim()
                val searchableNoticeText = "$heading $contextText"
                if (!matchesPostAndResult(searchableNoticeText, post)) return
                val cleanTitle = titleText.replace(Regex("\\s+"), " ").trim().take(160)
                    .ifBlank { "$post - ফলাফল প্রকাশ" }
                val noticeType = classifyNotice(titleText, contextText)
                val typeLabel = when (noticeType) {
                    "EXAM" -> "পরীক্ষা / ভাইভা সংক্রান্ত আপডেট"
                    "APPLICATION" -> "আবেদন সংক্রান্ত আপডেট"
                    else -> "ফলাফল সংক্রান্ত আপডেট"
                }
                val message = "$organization - $post\n$typeLabel পাওয়া গেছে।\nপ্রকাশের তারিখ: ${formatDate(publishedDate)}\nলিংক খুলে বিস্তারিত দেখুন।"
                found.add(FoundNotice(cleanTitle, targetUrl, formatIsoDate(publishedDate), noticeType, organization, post, message, isFinalResultNotice(titleText, contextText)))
            }

            // Check the detail page title itself.
            if (matchesPostAndResult("${document.title()} $pageText", post)) {
                addMatchedNotice(document.title(), pageText, pageUrl, pagePublishedDate)
            }

            // Inspect notice rows and OCR linked scans where text is embedded in a PDF/image.
            var ocrAttachmentsChecked = 0
            for (link in document.select("a[href]")) {
                val href = link.absUrl("href")
                if (href.isBlank() || !isSafeHttpUrl(href)) continue
                var rowText = link.text() + " " + link.attr("title") + " " +
                    link.attr("aria-label") + " " + href
                var rowTitle = ""
                // Prefer a single notice row/card. Walking up to a whole table can
                // mix several vacancies and incorrectly attach another post's notice.
                val rowContainer = link.parents().firstOrNull {
                    it.tagName() == "tr" || it.tagName() == "li" ||
                        it.tagName() == "article" ||
                        it.classNames().any { name ->
                            name.contains("notice", true) || name.contains("news", true) ||
                                name.contains("item", true) || name.contains("post", true)
                        }
                } ?: link.parent()
                if (rowContainer != null) {
                    rowText += " " + rowContainer.text()
                    rowTitle = rowContainer.text()
                }
                rowText += " " + link.select("img[alt]").joinToString(" ") { it.attr("alt") }
                val headingCandidates = listOf(
                    link.text().trim(),
                    link.attr("title").trim(),
                    link.attr("aria-label").trim(),
                    link.select("img[alt]").first()?.attr("alt").orEmpty().trim(),
                    rowTitle.trim()
                ).filter { it.isNotBlank() }
                // Some portals put the heading in the table row and label the
                // clickable file link only as "View" or "Download".
                val linkHeading = headingCandidates.firstOrNull {
                    matchesPostAndResult(it, post)
                } ?: rowTitle.trim().ifBlank { headingCandidates.firstOrNull().orEmpty() }
                if (matchesPostAndResult(linkHeading, post) && organizationMatches(rowText)) {
                    addMatchedNotice(
                        linkHeading,
                        rowText,
                        href,
                        parseDateFromText(rowText) ?: pagePublishedDate
                    )
                }

                val isScannedAttachment = Regex(
                    """(?i)\.(pdf|png|jpe?g|webp)(?:[?#].*)?$"""
                ).containsMatchIn(href) ||
                    rowText.contains("pdf", ignoreCase = true) ||
                    rowText.contains("download", ignoreCase = true) ||
                    rowText.contains("দেখুন") ||
                    rowText.contains("ডাউনলোড")
                if (isScannedAttachment && ocrAttachmentsChecked < 4) {
                    ocrAttachmentsChecked++
                    val ocrText = ocrAttachmentText(href)
                    if (ocrText.isNotBlank() &&
                        matchesPostAndResult(ocrText, post) &&
                        organizationMatches(rowText + " " + ocrText)
                    ) {
                        val titleFromOcr = ocrText.lines()
                            .firstOrNull { it.isNotBlank() && matchesPostAndResult(it, post) }
                            ?.take(150)
                            ?: rowTitle.takeIf { it.isNotBlank() && matchesPostAndResult(it, post) }
                            ?: "$post - OCR notice"
                        addMatchedNotice(
                            titleFromOcr,
                            rowText + " " + ocrText,
                            href,
                            parseDateFromText(rowText + " " + ocrText) ?: pagePublishedDate
                        )
                    }
                }
            }

            // Detect standalone notice images from their alt/title and nearby row text.
            for (img in document.select("img[src]")) {
                val imageUrl = img.absUrl("src")
                if (imageUrl.isBlank() || !isSafeHttpUrl(imageUrl)) continue
                val imageContext = img.attr("alt") + " " + img.attr("title") + " " +
                    img.parent()?.parent()?.text().orEmpty()
                var searchableImageText = imageContext
                if (ocrAttachmentsChecked < 4 &&
                    (imageUrl.substringBefore("?").lowercase(Locale.ROOT).matches(Regex(".*\\.(png|jpe?g|webp)$")))
                ) {
                    ocrAttachmentsChecked++
                    searchableImageText += " " + ocrAttachmentText(imageUrl)
                }
                if (matchesPostAndResult(searchableImageText, post) &&
                    organizationMatches(searchableImageText)
                ) {
                    addMatchedNotice(
                        searchableImageText.take(150),
                        searchableImageText,
                        imageUrl,
                        parseDateFromText(searchableImageText) ?: pagePublishedDate
                    )
                }
            }
            // Follow relevant links on the same host only.
            val links = document.select("a[href]")

            for (link in links) {
                val href = link.absUrl("href")
                val linkText = link.text().lowercase(Locale.ROOT)
                val linkUrl = href.lowercase(Locale.ROOT)

                if (
                    href.isBlank() ||
                    !isSafeHttpUrl(href) ||
                    href in visited
                ) {
                    continue
                }

                val linkHost = try {
                    URL(href).host.lowercase(Locale.ROOT)
                } catch (e: Exception) {
                    continue
                }

                if (linkHost !in allowedHosts) {
                    continue
                }

                // "View", "Details" and icon-only links are common on official
                // notice boards. Include their nearest row/card text when deciding
                // which detail pages to follow.
                val linkContext = link.parents().firstOrNull {
                    it.tagName() == "tr" || it.tagName() == "li" ||
                        it.tagName() == "article" ||
                        it.classNames().any { name ->
                            name.contains("notice", true) || name.contains("news", true) ||
                                name.contains("item", true) || name.contains("post", true)
                        }
                }?.text().orEmpty()
                val relevant = keywords.any { keyword ->
                    linkText.contains(keyword) ||
                    linkUrl.contains(keyword) ||
                    linkContext.contains(keyword, ignoreCase = true)
                }

                if (relevant && queue.size < 20) {
                    queue.add(href)
                }
            }
        }

        return found.distinctBy {
            "${it.url}|${it.type}"
        }
    }

    private fun matchesPostAndResult(text: String, post: String): Boolean {
        if (!PostDesignationMatcher.matches(text, post)) return false
        val normalized = normalize(text)

        val updateTerms = listOf(
            // Application / registration / correction / deadline
            "apply", "applied", "applicant", "applicants", "application",
            "application form", "application process", "application start", "application started",
            "application deadline", "application date", "application extended", "application extension",
            "application correction", "application status", "online application", "apply online",
            "last date to apply", "আবেদন", "আবেদনের", "আবেদনপত্র", "আবেদন ফরম", "আবেদন ফর্ম",
            "আবেদন শুরু", "আবেদন গ্রহণ", "আবেদনের সময়", "আবেদনের তারিখ", "আবেদনের শেষ",
            "আবেদনের সময়সীমা", "আবেদনের মেয়াদ", "আবেদনের সময়সীমা", "আবেদনের মেয়াদ",
            "আবেদনের সময় বৃদ্ধি", "আবেদন সংশোধন", "অনলাইনে আবেদন", "নিবন্ধন",

            // Preliminary / screening / MCQ / initial shortlisting
            "mcq", "multiple choice", "multiple choice question", "preli", "preliminary",
            "preliminary test", "preliminary exam", "screening test", "screening examination",
            "aptitude test", "qualifying test", "shortlist", "short listed", "shortlisted",
            "preliminary result", "mcq result", "প্রিলি", "প্রিলিমিনারি", "প্রাথমিক",
            "প্রাথমিক বাছাই", "প্রাথমিক বাছাই পরীক্ষা", "বাছাই পরীক্ষা", "নৈর্ব্যক্তিক",
            "এমসিকিউ", "বাছাইকৃত", "প্রাথমিকভাবে নির্বাচিত", "প্রাথমিক ফলাফল",
            "প্রাথমিক পরীক্ষার ফলাফল", "যোগ্য প্রার্থীর তালিকা", "সংক্ষিপ্ত তালিকা",

            // Exam / admit card / schedule / seat plan
            "exam", "examination", "exam schedule", "examination schedule", "exam date",
            "examination date", "date of examination", "exam time", "exam center", "exam centre",
            "seat plan", "admit card", "download admit", "পরীক্ষা", "পরীক্ষার", "পরীক্ষার তারিখ",
            "পরীক্ষার সময়", "পরীক্ষার সময়", "পরীক্ষার সময়সূচি", "পরীক্ষার সময়সূচি",
            "পরীক্ষার কেন্দ্র", "পরীক্ষাকেন্দ্র", "আসন বিন্যাস", "প্রবেশপত্র", "এডমিট কার্ড",

            // Written examination
            "written", "written test", "written exam", "written examination",
            "written result", "লিখিত", "লিখিত পরীক্ষা", "লিখিত পরীক্ষার",
            "লিখিত পরীক্ষার তারিখ", "লিখিত পরীক্ষার সময়সূচি", "লিখিত পরীক্ষার ফলাফল",
            "লিখিত পরীক্ষায় উত্তীর্ণ", "লিখিত পরীক্ষায় উত্তীর্ণ",

            // Practical / demonstration / typing / physical / skill / trade tests
            "practical", "practical test", "practical exam", "practical examination",
            "practical result", "demonstration", "demonstration class", "demo class",
            "teaching demonstration", "class demonstration", "typing test", "computer test",
            "skill test", "trade test", "driving test", "physical test", "physical examination",
            "fitness test", "field test", "performance test",
            "ব্যবহারিক", "ব্যবহারিক পরীক্ষা", "ব্যবহারিক পরীক্ষার", "ব্যবহারিক পরীক্ষার ফলাফল",
            "প্রদর্শন ক্লাস", "প্রদর্শনী ক্লাস", "ডেমো ক্লাস", "শ্রেণি প্রদর্শন",
            "টাইপিং পরীক্ষা", "কম্পিউটার পরীক্ষা", "দক্ষতা পরীক্ষা", "কারিগরি পরীক্ষা",
            "ড্রাইভিং পরীক্ষা", "শারীরিক পরীক্ষা", "শারীরিক যোগ্যতা পরীক্ষা",

            // Viva / oral / interview
            "viva", "viva voce", "viva exam", "viva examination", "viva date", "viva schedule",
            "viva result", "oral exam", "oral examination", "interview", "interview date",
            "interview schedule", "interview call", "মৌখিক", "মৌখিক পরীক্ষা", "মৌখিক পরীক্ষার",
            "মৌখিক পরীক্ষার তারিখ", "মৌখিক পরীক্ষার সময়সূচি", "ভাইভা", "ভাইভার",
            "ভাইভার তারিখ", "ভাইভার সময়সূচি", "ভাইভা তালিকা", "ভাইভা পরীক্ষার ফলাফল",
            "সাক্ষাৎকার", "সাক্ষাৎকারের তারিখ", "সাক্ষাৎকারের সময়সূচি", "সাক্ষাৎকারের জন্য",

            // Verification / medical / police / appointment / joining / waiting list
            "document verification", "documents verification", "certificate verification",
            "original certificate", "original documents", "police verification", "medical test",
            "medical examination", "health examination", "appointment", "appointment letter",
            "joining", "joining letter", "waiting list", "panel", "recommendation",
            "নথিপত্র যাচাই", "কাগজপত্র যাচাই", "সনদ যাচাই", "মূল সনদ", "মূল কাগজপত্র",
            "পুলিশ ভেরিফিকেশন", "পুলিশ যাচাই", "স্বাস্থ্য পরীক্ষা", "চিকিৎসা পরীক্ষা",
            "নিয়োগপত্র", "নিয়োগপত্র", "নিয়োগের জন্য", "নিয়োগের জন্য", "যোগদান",
            "যোগদানের তারিখ", "অপেক্ষমাণ তালিকা", "অপেক্ষমান তালিকা", "প্যানেল",
            "সুপারিশপ্রাপ্ত", "সুপারিশকৃত প্রার্থী",

            // Results / merit / selection / final
            "result", "results", "merit list", "selected", "selection", "qualified",
            "published result", "final result", "final merit list", "final selection",
            "final selected candidates", "final recommendation", "final appointment",
            "final selection list", "final list", "চূড়ান্ত", "চূড়ান্ত",
            "চূড়ান্ত ফলাফল", "চূড়ান্ত ফলাফল", "চূড়ান্ত মেধা তালিকা", "চূড়ান্ত মেধা তালিকা",
            "চূড়ান্তভাবে নির্বাচিত", "চূড়ান্তভাবে নির্বাচিত", "চূড়ান্ত সুপারিশ", "চূড়ান্ত সুপারিশ",
            "চূড়ান্তভাবে সুপারিশ", "চূড়ান্তভাবে সুপারিশ", "নিয়োগের চূড়ান্ত ফলাফল", "নিয়োগের চূড়ান্ত ফলাফল",
            "উত্তীর্ণ", "কৃতকার্য", "নির্বাচিত", "মনোনীত", "ফলাফল", "রেজাল্ট",
            "মেধা তালিকা", "ফলাফল প্রকাশ", "রেজাল্ট প্রকাশ", "নির্বাচিত প্রার্থীদের তালিকা",

            // Additional recruitment and examination notice variations.
            "notification", "corrigendum", "amendment", "revised notice", "addendum",
            "candidate list", "eligible candidates", "rejected candidates", "application accepted",
            "payment confirmation", "fee payment", "user id", "applicant id", "admission card",
            "download card", "exam postponed", "postponed examination", "rescheduled", "new schedule",
            "schedule changed", "date changed", "center changed", "venue changed", "seat arrangement",
            "document submission", "document checking", "original documents", "objection", "appeal",
            "re-evaluation", "recheck", "re-checking", "re-exam", "repeat examination",
            "panel list", "waiting list", "waiting candidates", "appointment", "joining instruction",
            "joining deadline", "medical verification", "physical fitness", "psychological test",
            "computer skill", "typing skill", "demonstration lesson", "class test", "teaching demo",
            "বিজ্ঞপ্তি", "সংশোধনী", "নিয়োগ বিজ্ঞপ্তি সংশোধন", "নিয়োগ বিজ্ঞপ্তি সংশোধন",
            "প্রার্থীর তালিকা", "যোগ্য প্রার্থীর তালিকা", "বাতিল প্রার্থীর তালিকা", "আবেদন গৃহীত",
            "আবেদন বাতিল", "ফি জমা", "ফি পরিশোধ", "পেমেন্ট নিশ্চিতকরণ", "টাকা জমা",
            "প্রবেশপত্র ডাউনলোড", "প্রবেশপত্র বিতরণ", "প্রবেশপত্র সংক্রান্ত", "পরীক্ষা স্থগিত",
            "পরীক্ষা পেছানো", "পরীক্ষা পুনর্নির্ধারণ", "পরীক্ষার তারিখ পরিবর্তন", "কেন্দ্র পরিবর্তন",
            "ভেন্যু পরিবর্তন", "নতুন সময়সূচি", "নতুন সময়সূচি", "সংশোধিত সময়সূচি",
            "সংশোধিত সময়সূচি", "পরীক্ষার্থীদের নির্দেশনা", "বিশেষ নির্দেশনা", "পরীক্ষার নির্দেশনা",
            "নথি জমা", "কাগজপত্র জমা", "মূল সনদ জমা", "কাগজপত্র পরীক্ষা", "আপত্তি", "অভিযোগ",
            "পুনঃনিরীক্ষণ", "পুনরায় পরীক্ষা", "পুনরায় পরীক্ষা", "পুনঃপরীক্ষা", "পুনঃপরীক্ষার তারিখ",
            "প্যানেল তালিকা", "নিয়োগের সুপারিশ", "নিয়োগের সুপারিশ", "যোগদান নির্দেশনা",
            "যোগদানের সময়সীমা", "যোগদানের সময়সীমা", "নিয়োগ বাতিল", "নিয়োগ বাতিল",
            "নিয়োগ স্থগিত", "নিয়োগ স্থগিত", "ফলাফল সংশোধন", "সংশোধিত ফলাফল", "মেডিকেল পরীক্ষা",
            "শারীরিক যোগ্যতা", "মনস্তাত্ত্বিক পরীক্ষা", "টাইপিং দক্ষতা", "কম্পিউটার দক্ষতা",
            "প্রদর্শনী পাঠ", "শিক্ষণ প্রদর্শনী"
        )
        return updateTerms.any { term -> normalized.contains(normalize(term)) }
    }

    // --------------------------------------------------
    // BENGALI + ENGLISH OCR FOR IMAGE / SCANNED PDF
    // --------------------------------------------------

    private fun ocrAttachmentText(url: String): String {
        var api: TessBaseAPI? = null
        var downloadedFile: File? = null
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            val request = Request.Builder().url(url).get().build()
            val response = client.newCall(request).execute()
            val contentType = response.header("Content-Type").orEmpty()
            val bytes = response.use { res ->
                if (!res.isSuccessful) return ""
                val body = res.body ?: return ""
                if (body.contentLength() > 12L * 1024L * 1024L) return ""
                body.bytes()
            }
            if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) return ""

            val tessRoot = ensureBengaliOcrData() ?: return ""
            api = TessBaseAPI()
            if (!api.init(tessRoot.absolutePath, "ben+eng")) return ""

            val output = StringBuilder()
            val isPdf = url.substringBefore("?").lowercase(Locale.ROOT).endsWith(".pdf") ||
                contentType.contains("pdf", ignoreCase = true) ||
                (bytes.size >= 4 && bytes[0] == 0x25.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x44.toByte() && bytes[3] == 0x46.toByte())
            if (isPdf) {
                downloadedFile = File.createTempFile("ali_notice_ocr_", ".pdf", applicationContext.cacheDir)
                FileOutputStream(downloadedFile).use { it.write(bytes) }
                descriptor = ParcelFileDescriptor.open(downloadedFile, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(descriptor)
                val pageCount = minOf(renderer.pageCount, 3)
                for (pageIndex in 0 until pageCount) {
                    val page = renderer.openPage(pageIndex)
                    val scale = minOf(2f, 1400f / page.width.toFloat())
                    val bitmap = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(1),
                        (page.height * scale).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888
                    )
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    api.setImage(bitmap)
                    output.append(api.getUTF8Text()).append("\n")
                    bitmap.recycle()
                    page.close()
                }
            } else {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return ""
                val maxSide = maxOf(bitmap.width, bitmap.height)
                val scaled = if (maxSide > 2000) {
                    val ratio = 2000f / maxSide
                    Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1),
                        true
                    )
                } else bitmap
                api.setImage(scaled)
                output.append(api.getUTF8Text())
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
            }
            return output.toString().take(12000)
        } catch (e: Exception) {
            Log.w(TAG, "OCR attachment could not be read: $url", e)
            return ""
        } finally {
            try { renderer?.close() } catch (_: Exception) { }
            try { descriptor?.close() } catch (_: Exception) { }
            try { downloadedFile?.delete() } catch (_: Exception) { }
            try { api?.end() } catch (_: Exception) { }
        }
    }

    private fun ensureBengaliOcrData(): File? {
        val root = File(applicationContext.filesDir, "tesseract")
        val dataDir = File(root, "tessdata")
        if (!dataDir.exists() && !dataDir.mkdirs()) return null

        for (language in listOf("ben", "eng")) {
            val model = File(dataDir, "$language.traineddata")
            if (model.exists() && model.length() > 100_000L) continue
            val modelUrl = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$language.traineddata"
            try {
                val request = Request.Builder().url(modelUrl).get().build()
                val response = client.newCall(request).execute()
                response.use { res ->
                    if (!res.isSuccessful) return null
                    val body = res.body ?: return null
                    if (body.contentLength() > 20L * 1024L * 1024L) return null
                    val modelBytes = body.bytes()
                    if (modelBytes.size < 100_000) return null
                    FileOutputStream(model).use { it.write(modelBytes) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not download OCR model: $language", e)
                return null
            }
        }
        return root
    }

    // --------------------------------------------------
    // NOTICE TYPE DETECTION
    // --------------------------------------------------

    private fun isFinalResultNotice(title: String, body: String): Boolean {
        val text = normalize("$title $body")
        val finalTerms = listOf(
            "final result", "final merit list", "final selection", "final selected candidates",
            "final appointment", "final recommendation", "final selection list",
            "চূড়ান্ত ফলাফল", "চূড়ান্ত ফলাফল", "চূড়ান্ত মেধা তালিকা", "চূড়ান্ত মেধা তালিকা",
            "চূড়ান্তভাবে নির্বাচিত", "চূড়ান্তভাবে নির্বাচিত", "চূড়ান্ত নিয়োগ", "চূড়ান্ত নিয়োগ",
            "নিয়োগের জন্য চূড়ান্ত সুপারিশ", "নিয়োগের জন্য চূড়ান্ত সুপারিশ",
            "চূড়ান্তভাবে সুপারিশ", "চূড়ান্তভাবে সুপারিশ", "নিয়োগের চূড়ান্ত ফলাফল", "নিয়োগের চূড়ান্ত ফলাফল"
        )
        return finalTerms.any { text.contains(normalize(it)) }
    }

    private fun classifyNotice(
        title: String,
        body: String
    ): String {
        val text = normalize("$title $body")

        val resultWords = listOf(
            "result", "results", "merit list", "selected candidates", "final result",
            "প্রিলি ফলাফল", "প্রিলিমিনারি ফলাফল", "লিখিত পরীক্ষার ফলাফল",
            "ভাইভা ফলাফল", "মৌখিক পরীক্ষার ফলাফল", "চূড়ান্ত ফলাফল",
            "ফলাফল প্রকাশ", "রেজাল্ট প্রকাশ", "ফলাফল", "রেজাল্ট"
        )

        val applicationWords = listOf(
            "application", "apply online", "application deadline", "application extended",
            "application correction", "আবেদন", "আবেদনপত্র", "আবেদন ফরম",
            "আবেদনের শেষ", "আবেদনের সময়", "আবেদনের তারিখ", "আবেদন সংশোধন"
        )

        val examWords = listOf(
            "exam schedule", "examination date", "admit card", "written examination",
            "viva examination", "mcq", "preliminary", "preli", "screening test",
            "practical", "practical test", "demonstration class", "demo class",
            "typing test", "computer test", "skill test", "trade test", "physical test",
            "driving test", "interview", "document verification", "certificate verification",
            "medical test", "police verification", "পরীক্ষার সময়সূচি", "পরীক্ষার সময়সূচি",
            "প্রবেশপত্র", "লিখিত পরীক্ষা", "মৌখিক পরীক্ষা", "পরীক্ষার তারিখ", "প্রিলি",
            "প্রিলিমিনারি", "প্রাথমিক বাছাই", "এমসিকিউ", "নৈর্ব্যক্তিক", "ব্যবহারিক",
            "প্রদর্শন ক্লাস", "ডেমো ক্লাস", "টাইপিং পরীক্ষা", "কম্পিউটার পরীক্ষা",
            "দক্ষতা পরীক্ষা", "কারিগরি পরীক্ষা", "শারীরিক পরীক্ষা", "ড্রাইভিং পরীক্ষা",
            "সাক্ষাৎকার", "কাগজপত্র যাচাই", "সনদ যাচাই", "স্বাস্থ্য পরীক্ষা",
            "পুলিশ ভেরিফিকেশন", "ভাইভা"
        )

        return when {
            resultWords.any {
                text.contains(normalize(it))
            } -> "RESULT"

            examWords.any {
                text.contains(normalize(it))
            } -> "EXAM"

            applicationWords.any {
                text.contains(normalize(it))
            } -> "APPLICATION"

            else -> "NOTICE"
        }
    }

    private fun containsExactRoll(
        text: String,
        roll: String
    ): Boolean {
        if (roll.isBlank()) return false

        val normalizedText = convertBanglaDigits(text)
        val normalizedRoll = convertBanglaDigits(roll).trim()

        val pattern = Regex(
            "(?<![\\p{L}\\p{N}])" +
            Regex.escape(normalizedRoll) +
            "(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE
        )

        return pattern.containsMatchIn(normalizedText)
    }

    private fun hasRollReferences(text: String): Boolean {
        val normalized = normalize(text)

        val markers = listOf(
            "roll",
            "roll no",
            "roll number",
            "রোল",
            "রোল নম্বর",
            "রোল নং",
            "candidate list",
            "প্রার্থী তালিকা"
        )

        return markers.any {
            normalized.contains(normalize(it))
        }
    }

    // --------------------------------------------------
    // FETCH WEBSITE
    // --------------------------------------------------

    private fun fetchPage(url: String): Document? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (compatible; ALIJOBMATE/2.0)"
                )
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return null
                }

                val contentType =
                    response.header("Content-Type") ?: ""

                if (!contentType.contains("text/html", true)) {
                    return null
                }

                val html = response.body?.string()
                    ?: return null

                Jsoup.parse(html, response.request.url.toString())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read page: $url", e)
            null
        }
    }

    private fun isSafeHttpUrl(value: String): Boolean {
        return try {
            val url = URL(value)

            url.protocol.equals("https", true) &&
            url.host.isNotBlank()
        } catch (e: Exception) {
            false
        }
    }

    // --------------------------------------------------
    // PUBLICATION DATE DETECTION
    // --------------------------------------------------

    private fun extractPublishedDate(
        document: Document
    ): Date? {

        val metadataSelectors = listOf(
            "meta[property=article:published_time]",
            "meta[property=og:published_time]",
            "meta[name=date]",
            "meta[name=pubdate]",
            "meta[name=publishdate]",
            "meta[name=DC.date]"
        )

        for (selector in metadataSelectors) {
            val value = document.selectFirst(selector)
                ?.attr("content")
                ?.takeIf { it.isNotBlank() }

            if (value != null) {
                parseDateFromText(value)?.let { return it }
            }
        }

        for (element in document.select("time[datetime]")) {
            parseDateFromText(
                element.attr("datetime")
            )?.let { return it }
        }

        val labels = listOf(
            "published",
            "publication date",
            "published on",
            "date of publication",
            "প্রকাশের তারিখ",
            "প্রকাশিত",
            "প্রকাশের সময়",
            "নোটিশের তারিখ"
        )

        val elements = document.select(
            "time, .date, .published, .post-date, " +
            ".entry-date, .news-date, .notice-date, p, span"
        )

        for (element in elements.take(300)) {
            val text = element.text().trim()

            if (text.isBlank() || text.length > 180) {
                continue
            }

            val normalized = normalize(text)

            if (
                labels.any {
                    normalized.contains(normalize(it))
                }
            ) {
                parseDateFromText(text)?.let {
                    return it
                }
            }
        }

        // No reliable publication date: do not create an alert.
        return null
    }

    private fun parseDateFromText(value: String): Date? {
        val text = convertBanglaDigits(value)

        val patterns = listOf(
            Regex("""\b\d{4}[-/]\d{1,2}[-/]\d{1,2}\b"""),
            Regex("""\b\d{1,2}[-/]\d{1,2}[-/]\d{4}\b"""),
            Regex(
                """\b\d{1,2}\s+(January|February|March|April|May|June|July|August|September|October|November|December)\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            ),
            // Month-first dates used by CPSCR, e.g. "December 15, 2026".
            Regex(
                """\b(January|February|March|April|May|June|July|August|September|October|November|December)\s+\d{1,2},?\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\b\d{1,2}\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2},?\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\b\d{1,2}[- ]+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[- ]+\d{4}\b""",
                RegexOption.IGNORE_CASE
            )
        )

        for (pattern in patterns) {
            val match = pattern.find(text) ?: continue

            parseDate(match.value)?.let {
                return it
            }
        }

        return null
    }

    private fun parseDate(value: String): Date? {
        val text = convertBanglaDigits(value).trim()

        val formats = listOf(
            "yyyy-MM-dd",
            "yyyy/MM/dd",
            "dd-MM-yyyy",
            "dd/MM/yyyy",
            "d MMMM yyyy",
            "dd MMMM yyyy",
            "d MMM yyyy",
            "dd MMM yyyy",
            "MMMM d, yyyy",
            "MMMM dd, yyyy",
            "MMM d, yyyy",
            "MMM dd, yyyy",
            "MMMM d yyyy",
            "MMM d yyyy",
            "d-MMM-yyyy",
            "dd-MMM-yyyy",
            "d-MMMM-yyyy",
            "dd-MMMM-yyyy",
            "MMM dd yyyy"
        )

        for (format in formats) {
            try {
                val parser = SimpleDateFormat(
                    format,
                    Locale.ENGLISH
                )

                parser.isLenient = false

                val parsed = parser.parse(text)

                if (parsed != null) {
                    return parsed
                }
            } catch (_: Exception) {
                // Try next date format.
            }
        }

        return null
    }

    // --------------------------------------------------
    // DATE HELPERS
    // --------------------------------------------------

    private fun convertBanglaDigits(value: String): String {
        val bangla = "০১২৩৪৫৬৭৮৯"
        val english = "0123456789"

        var result = value

        for (i in bangla.indices) {
            result = result.replace(
                bangla[i],
                english[i]
            )
        }

        return result
    }

    private fun normalize(value: String): String {
        return convertBanglaDigits(value)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun formatDate(date: Date): String {
        return SimpleDateFormat(
            "dd MMM yyyy",
            Locale.ENGLISH
        ).format(date)
    }

    private fun formatIsoDate(date: Date): String {
        return SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(date)
    }

    private fun today(): String {
        return SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date())
    }

    // --------------------------------------------------
    // ANDROID NOTIFICATIONS
    // --------------------------------------------------

    private fun sendNotification(
        title: String,
        message: String,
        url: String,
        notificationId: Int = url.hashCode()
    ): Boolean {
        try {
            if (
                Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }

            val manager =
                applicationContext.getSystemService(
                    Context.NOTIFICATION_SERVICE
                ) as NotificationManager
            if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) {
                return false
            }

            createNotificationChannel()
            if (Build.VERSION.SDK_INT >= 26) {
                val channel = manager.getNotificationChannel(currentChannelId(applicationContext))
                if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                    return false
                }
            }

            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(url)
            )

            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )

            val builder =
                if (Build.VERSION.SDK_INT >= 26) {
                    Notification.Builder(
                        applicationContext,
                        currentChannelId(applicationContext)
                    )
                } else {
                    Notification.Builder(applicationContext)
                }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                val prefs = AppSecurePreferences.get(applicationContext)
                val soundString = prefs.getString("notice_sound_uri", null)
                val soundUri = soundString?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
                val alarmMode = prefs.getBoolean("notice_silent_override", false)
                val vibration = prefs.getBoolean("notice_vibration_enabled", true)
                val attributes = AudioAttributes.Builder()
                    .setUsage(if (alarmMode) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                builder.setSound(soundUri, attributes)
                if (vibration) builder.setVibrate(longArrayOf(0, 250, 120, 250))
            }

            val notification = builder
                .setSmallIcon(R.drawable.ic_notification_ali_jobmate)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(
                    Notification.BigTextStyle()
                        .bigText(message)
                )
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            manager.notify(
                notificationId,
                notification
            )
            return true

        } catch (e: Exception) {
            Log.e(TAG, "Notification display failed", e)
            return false
        }
    }

    private fun createNotificationChannel() {
        createNotificationChannel(applicationContext)
    }
}
