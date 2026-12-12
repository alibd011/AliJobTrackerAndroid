
package com.ali.jobtracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URL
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
        private const val CHANNEL_ID = "ali_job_notices"
        private const val TAG = "AliJobTracker"

        fun schedule(context: Context, minutes: Long = 15) {
            // Android WorkManager periodic minimum is 15 minutes.
            val interval = minutes.coerceAtLeast(15)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request =
                PeriodicWorkRequestBuilder<NoticeWorker>(
                    interval,
                    TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }

    private val db by lazy {
        FirebaseFirestore.getInstance()
    }

    private val auth by lazy {
        FirebaseAuth.getInstance()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private data class FoundNotice(
        val title: String,
        val url: String,
        val date: String,
        val organization: String,
        val post: String
    )

    override fun doWork(): Result {
        val user = auth.currentUser ?: return Result.success()

        if (!user.isAnonymous && !user.isEmailVerified) {
            return Result.success()
        }

        return try {
            val document = db.collection("users")
                .document(user.uid)
                .collection("private")
                .document("data")

            val snapshot = Tasks.await(document.get())

            if (!snapshot.exists()) {
                return Result.success()
            }

            val applications =
                snapshot.get("applications") as? List<*>
                    ?: emptyList<Any>()

            val existingNotifications =
                snapshot.get("notifications") as? List<*>
                    ?: emptyList<Any>()

            val knownUrls = mutableSetOf<String>()

            for (item in existingNotifications) {
                val map = item as? Map<*, *> ?: continue
                val url = map["url"]?.toString() ?: ""

                if (url.isNotBlank()) {
                    knownUrls.add(url)
                }
            }

            val newNotifications =
                mutableListOf<Map<String, Any>>()

            for (application in applications) {

                val job = application as? Map<*, *> ?: continue

                val organization =
                    job["organization"]?.toString()?.trim() ?: ""

                val post =
                    job["post"]?.toString()?.trim() ?: ""

                val applicationDate =
                    job["applicationDate"]?.toString()?.trim() ?: ""

                val officialUrl =
                    job["url"]?.toString()?.trim() ?: ""

                val customNoticeUrl =
                    job["noticeUrl"]?.toString()?.trim() ?: ""

                if (
                    organization.isBlank() ||
                    post.isBlank() ||
                    applicationDate.isBlank()
                ) {
                    continue
                }

                val applicationDateParsed =
                    parseDate(applicationDate) ?: continue

                val sources = linkedSetOf<String>()

                if (isSafeHttpUrl(officialUrl)) {
                    sources.add(officialUrl)
                }

                if (isSafeHttpUrl(customNoticeUrl)) {
                    sources.add(customNoticeUrl)
                }

                for (source in sources) {

                    val foundNotices = scanSource(
                        source = source,
                        organization = organization,
                        post = post,
                        applicationDate = applicationDateParsed
                    )

                    for (notice in foundNotices) {

                        if (notice.url in knownUrls) {
                            continue
                        }

                        knownUrls.add(notice.url)

                        val notification: Map<String, Any> = mapOf(
                            "title" to notice.title,
                            "message" to (
                                "${notice.organization} - ${notice.post}\n" +
                                "নোটিশ প্রকাশ: ${notice.date}"
                            ),
                            "url" to notice.url,
                            "type" to "NOTICE",
                            "date" to today(),
                            "read" to "false"
                        )

                        newNotifications.add(notification)
                    }
                }
            }

            if (newNotifications.isNotEmpty()) {

                val combined =
                    mutableListOf<Map<String, Any>>()

                combined.addAll(newNotifications)

                for (item in existingNotifications) {

                    val map = item as? Map<*, *> ?: continue
                    val safeMap = mutableMapOf<String, Any>()

                    for ((key, value) in map) {
                        if (key != null) {
                            safeMap[key.toString()] =
                                value ?: ""
                        }
                    }

                    combined.add(safeMap)
                }

                // Save history before displaying notifications.
                Tasks.await(
                    document.set(
                        mapOf("notifications" to combined),
                        SetOptions.merge()
                    )
                )

                for (notification in newNotifications) {
                    sendNotification(
                        title = notification["title"].toString(),
                        message = notification["message"].toString(),
                        url = notification["url"].toString()
                    )
                }
            }

            Result.success()

        } catch (e: Exception) {

            Log.e(TAG, "Notice monitoring failed", e)

            if (runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    private fun scanSource(
        source: String,
        organization: String,
        post: String,
        applicationDate: Date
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
            "notice",
            "circular",
            "recruitment",
            "result",
            "exam",
            "admit",
            "written",
            "viva",
            "archive",
            "older",
            "next",
            "page",
            "নোটিশ",
            "নিয়োগ",
            "পরীক্ষা",
            "ফলাফল",
            "প্রবেশপত্র",
            "মৌখিক",
            "লিখিত",
            "আর্কাইভ",
            "পরবর্তী",
            "পুরাতন"
        )

        val maxPages = 8
        var scannedPages = 0

        while (queue.isNotEmpty() && scannedPages < maxPages) {

            val pageUrl = queue.removeFirst()

            if (pageUrl in visited) {
                continue
            }

            visited.add(pageUrl)

            if (!isSafeHttpUrl(pageUrl)) {
                continue
            }

            val pageHost = try {
                URL(pageUrl).host.lowercase(Locale.ROOT)
            } catch (e: Exception) {
                continue
            }

            // Only follow pages on the original website host.
            if (pageHost != originalHost) {
                continue
            }

            val document = fetchPage(pageUrl) ?: continue
            scannedPages++

            val pageText = document.body()
                .text()
                .replace(Regex("\\s+"), " ")
                .trim()

            val normalizedText = normalize(pageText)
            val normalizedOrganization = normalize(organization)
            val normalizedPost = normalize(post)

            val organizationMatches =
                normalizedOrganization.isNotBlank() &&
                normalizedText.contains(normalizedOrganization)

            val postMatches =
                normalizedPost.isNotBlank() &&
                normalizedText.contains(normalizedPost)

            if (organizationMatches && postMatches) {

                val publishedDate = extractDate(pageText)

                if (
                    publishedDate != null &&
                    !publishedDate.before(applicationDate)
                ) {

                    val title = document.title()
                        .ifBlank { "$organization - $post Notice" }

                    found.add(
                        FoundNotice(
                            title = title,
                            url = pageUrl,
                            date = formatDate(publishedDate),
                            organization = organization,
                            post = post
                        )
                    )
                }
            }

            // Explore relevant archive and pagination links.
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

                if (linkHost != originalHost) {
                    continue
                }

                val relevant = keywords.any { keyword ->
                    linkText.contains(keyword) ||
                    linkUrl.contains(keyword)
                }

                if (relevant && queue.size < 20) {
                    queue.add(href)
                }
            }
        }

        return found.distinctBy { it.url }
    }

    private fun fetchPage(url: String) =
        try {
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (compatible; AliJobTracker/1.0)"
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

                Jsoup.parse(html, url)
            }

        } catch (e: Exception) {
            Log.w(TAG, "Unable to read page: $url", e)
            null
        }

    private fun isSafeHttpUrl(value: String): Boolean {
        return try {
            val url = URL(value)

            url.protocol.equals("https", true) &&
            !url.host.isNullOrBlank()

        } catch (e: Exception) {
            false
        }
    }

    private fun normalize(value: String): String {
        return value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parseDate(value: String): Date? {

        val formats = listOf(
            "yyyy-MM-dd",
            "dd-MM-yyyy",
            "dd/MM/yyyy",
            "yyyy/MM/dd",
            "d MMMM yyyy",
            "dd MMMM yyyy",
            "d MMM yyyy",
            "dd MMM yyyy"
        )

        for (format in formats) {
            try {
                val parser = SimpleDateFormat(
                    format,
                    Locale.ENGLISH
                )
                parser.isLenient = false
                val parsed = parser.parse(value)

                if (parsed != null) {
                    return parsed
                }
            } catch (_: Exception) {
                // Try the next format.
            }
        }

        return null
    }

    private fun extractDate(text: String): Date? {

        val normalized = convertBanglaDigits(text)

        val patterns = listOf(
            Regex("""\b\d{4}[-/]\d{1,2}[-/]\d{1,2}\b"""),
            Regex("""\b\d{1,2}[-/]\d{1,2}[-/]\d{4}\b"""),
            Regex(
                """\b\d{1,2}\s+(January|February|March|April|May|June|July|August|September|October|November|December)\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\b\d{1,2}\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{4}\b""",
                RegexOption.IGNORE_CASE
            )
        )

        for (pattern in patterns) {

            val match = pattern.find(normalized) ?: continue
            val parsed = parseDate(match.value)

            if (parsed != null) {
                return parsed
            }
        }

        return null
    }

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

    private fun formatDate(date: Date): String {
        return SimpleDateFormat(
            "dd MMM yyyy",
            Locale.ENGLISH
        ).format(date)
    }

    private fun today(): String {
        return SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.ENGLISH
        ).format(Date())
    }

    private fun sendNotification(
        title: String,
        message: String,
        url: String
    ) {

        try {
            if (
                Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            createNotificationChannel()

            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(url)
            )

            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                url.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )

            val builder = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(
                    applicationContext,
                    CHANNEL_ID
                )
            } else {
                Notification.Builder(applicationContext)
            }

            val notification = builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(
                    Notification.BigTextStyle()
                        .bigText(message)
                )
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            val manager =
                applicationContext.getSystemService(
                    Context.NOTIFICATION_SERVICE
                ) as NotificationManager

            manager.notify(
                url.hashCode(),
                notification
            )

        } catch (e: Exception) {
            Log.e(TAG, "Notification display failed", e)
        }
    }

    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= 26) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "Job Notice Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            )

            channel.description =
                "Notifications about relevant job circulars and notices"

            val manager =
                applicationContext.getSystemService(
                    Context.NOTIFICATION_SERVICE
                ) as NotificationManager

            manager.createNotificationChannel(channel)
        }
    }
}
