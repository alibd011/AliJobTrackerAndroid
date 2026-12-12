
package com.ali.jobtracker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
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
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class NoticeWorker(
    context: Context,
    params: WorkerParameters
) : Worker(context, params) {

    companion object {

        private const val WORK_NAME = "ali_job_notice_monitor"
        private const val CHANNEL_ID = "ali_job_notices"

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

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val db by lazy {
        FirebaseFirestore.getInstance()
    }

    private val auth by lazy {
        FirebaseAuth.getInstance()
    }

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

            val applicationList =
                snapshot.get("applications") as? List<*>
                    ?: emptyList<Any>()

            val existingNotifications =
                snapshot.get("notifications") as? List<*>
                    ?: emptyList<Any>()

            val knownUrls = mutableSetOf<String>()

            for (item in existingNotifications) {
                val map = item as? Map<*, *> ?: continue
                val url = map["url"]?.toString() ?: ""
                if (url.isNotBlank()) knownUrls.add(url)
            }

            val newNotifications =
                mutableListOf<Map<String, Any>>()

            for (application in applicationList) {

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
                ) continue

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

                    val found = scanSource(
                        source = source,
                        organization = organization,
                        post = post,
                        applicationDate = applicationDateParsed
                    )

                    for (notice in found) {

                        if (notice.url in knownUrls) continue

                        knownUrls.add(notice.url)

                        val notification = mapOf(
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

                        sendNotification(
                            notice.title,
                            "${notice.organization} - ${notice.post}",
                            notice.url
                        )
                    }
                }
            }

            if (newNotifications.isNotEmpty()) {

                val combined = mutableListOf<Map<String, Any>>()

                // Newest notifications first.
                combined.addAll(newNotifications)

                for (item in existingNotifications) {
                    val map = item as? Map<*, *> ?: continue

                    val safeMap = mutableMapOf<String, Any>()

                    for ((key, value) in map) {
                        if (key != null) {
                            safeMap[key.toString()] =
                                value?.toString() ?: ""
                        }
                    }

                    combined.add(safeMap)
                }

                Tasks.await(
                    document.set(
                        mapOf("notifications" to combined),
                        com.google.firebase.firestore.SetOptions.merge()
                    )
                )
            }

            Result.success()

        } catch (e: Exception) {

            android.util.Log.e(
                "AliJobTracker",
                "Notice monitoring failed",
                e
            )

            if (runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    // --------------------------------------------------
    // WEBSITE SCANNER
    // --------------------------------------------------

    private fun scanSource(
        source: String,
        organization: String,
        post: String,
        applicationDate: Date
    ): List<FoundNotice> {

        val results = mutableListOf<FoundNotice>()

        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()

        queue.add(source)

        // Limit scanning to avoid excessive website requests.
        // Includes relevant archive and pagination pages.
        val maxPages = 8
        var pagesRead = 0

        while (queue.isNotEmpty() && pagesRead < maxPages) {

            val currentUrl = queue.removeFirst()

            if (currentUrl in visited) continue
            visited.add(currentUrl)

            val document = fetchPage(currentUrl) ?: continue
            pagesRead++

            val pageTitle = document.title().trim()
            val pageText = document.body()?.text() ?: ""

            val fullText = "$pageTitle $pageText"

            val pageDate = extractDate(fullText)

            if (
                pageDate != null &&
                !pageDate.before(applicationDate) &&
                isRelevant(fullText, organization, post)
            ) {

                val notice = FoundNotice(
                    title = pageTitle.ifBlank {
                        "$organization - $post Notice"
                    },
                    url = currentUrl,
                    date = formatDate(pageDate),
                    organization = organization,
                    post = post
                )

                results.add(notice)
            }

            // Discover relevant notice links and archive pages.
            val links = document.select("a[href]")

            for (link in links) {

                val href = link.absUrl("href")
                if (!isSafeHttpUrl(href)) continue
                if (href in visited) continue

                val linkText = link.text().trim()
                val linkUrl = href.lowercase(Locale.ROOT)

                val isRelevantLink =
                    containsNoticeKeyword(linkText) ||
                    containsNoticeKeyword(linkUrl)

                if (isRelevantLink) {
                    queue.add(href)
                }
            }
        }

        return results
    }

    private fun fetchPage(url: String): Document? {

        return try {

            if (!isSafeHttpUrl(url)) return null

            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml")
                .build()

            client.newCall(request).execute().use { response ->

                if (!response.isSuccessful) return null

                val contentType =
                    response.header("Content-Type") ?: ""

                // This basic scanner handles HTML pages.
                // PDF files and JavaScript-only content need separate handling.
                if (!contentType.contains("html", true)) {
                    return null
                }

                val html = response.body?.string() ?: return null

                Jsoup.parse(html, url)
            }

        } catch (e: Exception) {
            android.util.Log.w(
                "AliJobTracker",
                "Could not read $url : ${e.message}"
            )
            null
        }
    }

    // --------------------------------------------------
    // RELEVANCE CHECK
    // --------------------------------------------------

    private fun normalize(value: String): List<String> {

        val ignored = setOf(
            "the", "and", "for", "with", "from",
            "limited", "ltd", "company", "co",
            "bangladesh", "government", "govt",
            "department", "ministry", "office",
            "of", "to", "a", "an"
        )

        return value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0980-\\u09FF ]"), " ")
            .split(Regex("\\s+"))
            .filter {
                it.length >= 2 && it !in ignored
            }
            .distinct()
    }

    private fun hasEnoughMatch(
        expected: String,
        actual: String
    ): Boolean {

        val wanted = normalize(expected)
        val found = normalize(actual).toSet()

        if (wanted.isEmpty()) return false

        val matched = wanted.count { it in found }

        // Require at least half the meaningful words.
        val minimum = if (wanted.size == 1) 1
                      else (wanted.size + 1) / 2

        return matched >= minimum
    }

    private fun isRelevant(
        text: String,
        organization: String,
        post: String
    ): Boolean {

        return hasEnoughMatch(organization, text) &&
                hasEnoughMatch(post, text)
    }

    private fun containsNoticeKeyword(value: String): Boolean {

        val keywords = listOf(
            "notice",
            "circular",
            "recruitment",
            "career",
            "job",
            "result",
            "exam",
            "examination",
            "admit",
            "viva",
            "written",
            "archive",
            "older",
            "previous",
            "next",
            "page",
            "নোটিশ",
            "নিয়োগ",
            "নিয়োগ",
            "ফলাফল",
            "পরীক্ষা",
            "প্রবেশপত্র",
            "লিখিত",
            "মৌখিক",
            "আর্কাইভ"
        )

        val text = value.lowercase(Locale.ROOT)

        return keywords.any { text.contains(it) }
    }

    // --------------------------------------------------
    // DATE EXTRACTION
    // --------------------------------------------------

    private fun extractDate(text: String): Date? {

        val patterns = listOf(
            Regex("\\b\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}\\b"),
            Regex("\\b\\d{1,2}[-/]\\d{1,2}[-/]\\d{4}\\b"),
            Regex("\\b\\d{1,2}\\s+(January|February|March|April|May|June|July|August|September|October|November|December)\\s+\\d{4}\\b", RegexOption.IGNORE_CASE),
            Regex("\\b(January|February|March|April|May|June|July|August|September|October|November|December)\\s+\\d{1,2},?\\s+\\d{4}\\b", RegexOption.IGNORE_CASE)
        )

        for (pattern in patterns) {

            val match = pattern.find(text) ?: continue
            val parsed = parseDate(match.value)

            if (parsed != null) return parsed
        }

        return null
    }

    private fun parseDate(value: String): Date? {

        val formats = listOf(
            "yyyy-MM-dd",
            "yyyy/MM/dd",
            "dd-MM-yyyy",
            "dd/MM/yyyy",
            "d-M-yyyy",
            "d/M/yyyy",
            "d MMMM yyyy",
            "d MMM yyyy",
            "MMMM d, yyyy",
            "MMMM d yyyy"
        )

        for (format in formats) {

            try {

                val formatter = SimpleDateFormat(
                    format,
                    Locale.ENGLISH
                )

                formatter.isLenient = false

                return formatter.parse(value.trim())

            } catch (_: Exception) {
                // Try the next format.
            }
        }

        return null
    }

    private fun formatDate(date: Date): String {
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
    // URL SAFETY
    // --------------------------------------------------

    private fun isSafeHttpUrl(value: String): Boolean {

        return try {

            val url = URL(value)

            url.protocol == "https" &&
                    !url.host.isNullOrBlank()

        } catch (_: Exception) {
            false
        }
    }

    // --------------------------------------------------
    // ANDROID NOTIFICATION
    // --------------------------------------------------

    private fun sendNotification(
        title: String,
        message: String,
        url: String
    ) {

        val context = applicationContext

        if (
            Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager =
            context.getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "Job Notices & Results",
                NotificationManager.IMPORTANCE_HIGH
            )

            manager.createNotificationChannel(channel)
        }

        val intent = Intent(
            context,
            MainActivity::class.java
        ).apply {

            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP

            putExtra("notice_url", url)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            url.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        val builder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(context)
            }

        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(
                android.app.Notification.BigTextStyle()
                    .bigText(message)
            )
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(url.hashCode(), notification)
    }
}
