package com.ali.jobtracker

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore

    private val prefs by lazy {
        getSharedPreferences("ali_job_tracker", MODE_PRIVATE)
    }

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout

    private var currentPage = "Home"
    private var webView: WebView? = null

    private val navy = Color.rgb(15, 31, 56)
    private val navyLight = Color.rgb(29, 49, 78)
    private val teal = Color.rgb(22, 184, 166)
    private val background = Color.rgb(246, 248, 252)
    private val ink = Color.rgb(31, 41, 55)
    private val muted = Color.rgb(110, 125, 145)
    private val white = Color.WHITE
    private val red = Color.rgb(220, 70, 70)

    private val today: String
        get() = SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date())

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    private fun profile(): JSONObject {
        return try {
            val array = JSONArray(
                prefs.getString("profiles", "[]")
            )
            array.optJSONObject(0) ?: JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun saveProfile(obj: JSONObject) {
        val array = JSONArray()
        array.put(obj)

        prefs.edit()
            .putString("profiles", array.toString())
            .apply()

        saveCloudData()
    }

    private fun applications(): JSONArray {
        return try {
            JSONArray(
                prefs.getString("applications", "[]")
            )
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveApplications(array: JSONArray) {
        prefs.edit()
            .putString("applications", array.toString())
            .apply()

        saveCloudData()
    }

    private fun notices(): JSONArray {
        return try {
            JSONArray(
                prefs.getString("notifications", "[]")
            )
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveNotices(array: JSONArray) {
        prefs.edit()
            .putString("notifications", array.toString())
            .apply()

        saveCloudData()
    }

    // --------------------------------------------------
    // FIREBASE
    // --------------------------------------------------

    private fun saveCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        val data = hashMapOf(
            "profiles" to listOf(profile().toMap()),
            "applications" to jsonArrayToList(applications()),
            "notifications" to jsonArrayToList(notices()),
            "updatedAt" to System.currentTimeMillis()
        )

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .set(data, SetOptions.merge())
    }

    private fun jsonArrayToList(
        array: JSONArray
    ): List<Map<String, Any?>> {
        val list = mutableListOf<Map<String, Any?>>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            list.add(obj.toMap())
        }

        return list
    }

    private fun JSONObject.toMap(): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        val keys = keys()

        while (keys.hasNext()) {
            val key = keys.next()
            val value = opt(key)

            map[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> value.toMap()
                is JSONArray -> jsonArrayToList(value)
                else -> value
            }
        }

        return map
    }

    private fun syncCloudData() {
        val user = auth.currentUser ?: return
        if (user.isAnonymous) return

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .get()
            .addOnSuccessListener { document ->

                if (!document.exists()) {
                    saveCloudData()
                    return@addOnSuccessListener
                }

                val cloudProfiles =
                    document.get("profiles") as? List<*>

                if (!cloudProfiles.isNullOrEmpty()) {
                    val first = cloudProfiles[0] as? Map<*, *>

                    if (first != null) {
                        val obj = JSONObject()

                        first.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        val array = JSONArray()
                        array.put(obj)

                        prefs.edit()
                            .putString("profiles", array.toString())
                            .apply()
                    }
                }

                val cloudJobs =
                    document.get("applications") as? List<*>

                if (cloudJobs != null) {
                    val array = JSONArray()

                    cloudJobs.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("applications", array.toString())
                        .apply()
                }

                val cloudNotices =
                    document.get("notifications") as? List<*>

                if (cloudNotices != null) {
                    val array = JSONArray()

                    cloudNotices.forEach {
                        val map = it as? Map<*, *> ?: return@forEach
                        val obj = JSONObject()

                        map.forEach { (key, value) ->
                            if (key != null) {
                                obj.put(
                                    key.toString(),
                                    value ?: JSONObject.NULL
                                )
                            }
                        }

                        array.put(obj)
                    }

                    prefs.edit()
                        .putString("notifications", array.toString())
                        .apply()
                }

                showPage("Home")
            }
    }

    // --------------------------------------------------
    // ACTIVITY START
    // --------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        createNotificationChannel()

        if (auth.currentUser == null) {
            showLogin()
        } else {
            syncCloudData()
            showPage("Home")
        }

        requestNotificationPermission()
    }

    // --------------------------------------------------
    // NOTIFICATION PERMISSION
    // --------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "ali_jobmate_alerts",
                "ALI JOBMATE Alerts",
                NotificationManager.IMPORTANCE_HIGH
            )

            channel.description =
                "Job exam, result and notice notifications"

            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager

            manager.createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    501
                )
            }
        }
    }
