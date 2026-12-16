package com.ali.jobmate

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

internal object LocalReminderScheduler {
    private fun workName(id: String, kind: String) = "jobmate_reminder_${id}_${kind}"

    fun schedule(context: Context, applicationId: String, kind: String, title: String, rawDate: String, enabled: Boolean, language: String = "bn") {
        val name = workName(applicationId, kind)
        if (!enabled) {
            WorkManager.getInstance(context).cancelUniqueWork(name)
            return
        }
        val date = JobCircularFilters.parseCircularDate(rawDate)
        if (date == null) {
            WorkManager.getInstance(context).cancelUniqueWork(name)
            return
        }
        val target = Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val delay = target.timeInMillis - System.currentTimeMillis()
        if (delay <= 0L) {
            WorkManager.getInstance(context).cancelUniqueWork(name)
            return
        }
        val data = Data.Builder().putString("reminder_title", title).putString("reminder_kind", kind).putString("app_language", language).build()
        val request = OneTimeWorkRequestBuilder<LocalReminderWorker>()
            .setInputData(data).setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag("ali_jobmate_reminders").build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }
}

internal class LocalReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val title = inputData.getString("reminder_title") ?: "Ali Jobmate"
        val kind = inputData.getString("reminder_kind") ?: "রিমাইন্ডার"
        val language = AppSecurePreferences.get(applicationContext)
            .getString("app_language", inputData.getString("app_language") ?: "bn") ?: "bn"
        val english = language == "en"
        val localizedKind = when (kind) {
            "deadline" -> if (english) "Application deadline" else "আবেদনের শেষ তারিখ"
            "fee" -> if (english) "Fee payment deadline" else "ফি জমার শেষ তারিখ"
            "admit" -> if (english) "Admit card download" else "প্রবেশপত্র ডাউনলোড"
            "exam" -> if (english) "Exam date" else "পরীক্ষার তারিখ"
            else -> if (english) "Reminder" else "রিমাইন্ডার"
        }
        val localizedTitle = if (english) title
            .replace("আবেদনের শেষ তারিখ: ", "Application deadline: ")
            .replace("ফি জমার শেষ তারিখ: ", "Fee payment deadline: ")
            .replace("প্রবেশপত্র ডাউনলোড: ", "Admit card download: ")
            .replace("পরীক্ষার তারিখ: ", "Exam date: ") else title
        return try {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(
                    "ali_jobmate_reminders", if (english) "Application & exam reminders" else "আবেদন ও পরীক্ষার রিমাইন্ডার",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = if (english) "Application deadline, fee, admit card and exam reminders" else "আবেদন, ফি, প্রবেশপত্র ও পরীক্ষার রিমাইন্ডার" })
            }
            val notification = NotificationCompat.Builder(applicationContext, "ali_jobmate_reminders")
                .setSmallIcon(R.drawable.ic_notification_ali_jobmate)
                .setContentTitle("Ali Jobmate • $localizedKind")
                .setContentText(localizedTitle).setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH).build()
            manager.notify((title + kind).hashCode(), notification)
            Result.success()
        } catch (_: SecurityException) { Result.success() }
        catch (_: Exception) { Result.retry() }
    }
}
