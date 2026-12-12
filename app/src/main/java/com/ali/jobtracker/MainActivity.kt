
package com.ali.jobtracker

import android.Manifest
import android.app.Activity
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
import android.webkit.*
import android.widget.*
import android.text.InputType
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.EmailAuthProvider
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

    private var web: WebView? = null
    private var selectedProfile = 0

    private val navy = Color.rgb(13, 27, 52)
    private val navyLight = Color.rgb(25, 45, 75)
    private val teal = Color.rgb(22, 184, 166)
    private val bg = Color.rgb(244, 247, 251)
    private val ink = Color.rgb(31, 41, 55)
    private val muted = Color.rgb(110, 125, 145)
    private val white = Color.WHITE

    private val today: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // --------------------------------------------------
    // LOCAL DATA
    // --------------------------------------------------

    private fun profiles(): JSONArray =
        try {
            JSONArray(prefs.getString("profiles", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

    private fun applications(): JSONArray =
        try {
            JSONArray(prefs.getString("applications", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

    private fun notices(): JSONArray =
        try {
            JSONArray(prefs.getString("notifications", "[]"))
        } catch (_: Exception) {
            JSONArray()
        }

    private fun saveProfiles(array: JSONArray) {
        prefs.edit().putString("profiles", array.toString()).apply()
        saveCloudData()
    }

    private fun saveApplications(array: JSONArray) {
        prefs.edit().putString("applications", array.toString()).apply()
        saveCloudData()
    }

    private fun saveNotices(array: JSONArray) {
        prefs.edit().putString("notifications", array.toString()).apply()
        saveCloudData()
    }

    // --------------------------------------------------
    // FIREBASE CLOUD
    // --------------------------------------------------

    private fun cloudDocument() =
        db.collection("users")
            .document(auth.currentUser!!.uid)
            .collection("private")
            .document("data")

    private fun jsonToList(array: JSONArray): List<Map<String, Any>> {
        val result = mutableListOf<Map<String, Any>>()

        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val map = mutableMapOf<String, Any>()

            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = obj.optString(key)
            }

            result.add(map)
        }

        return result
    }

    private fun listToJson(value: Any?): JSONArray {
        val result = JSONArray()
        val list = value as? List<*> ?: return result

        for (item in list) {
            val map = item as? Map<*, *> ?: continue
            val obj = JSONObject()

            for ((key, v) in map) {
                if (key != null) {
                    obj.put(key.toString(), v?.toString() ?: "")
                }
            }

            result.put(obj)
        }

        return result
    }

    private fun saveCloudData() {
        val user = auth.currentUser ?: return

        val data = hashMapOf(
            "profiles" to jsonToList(profiles()),
            "applications" to jsonToList(applications()),
            "notifications" to jsonToList(notices())
        )

        db.collection("users")
            .document(user.uid)
            .collection("private")
            .document("data")
            .set(data, SetOptions.merge())
            .addOnFailureListener {
                Toast.makeText(
                    this,
                    "Cloud Save Failed: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun loadCloudData(onComplete: () -> Unit) {
        val user = auth.currentUser

        if (user == null) {
            onComplete()
            return
        }

        cloudDocument()
            .get()
            .addOnSuccessListener { document ->

                if (document.exists()) {
                    val cloudProfiles = listToJson(document.get("profiles"))
                    val cloudApplications = listToJson(document.get("applications"))
                    val cloudNotices = listToJson(document.get("notifications"))

                    // Do not replace existing local data with empty cloud data.
                    val editor = prefs.edit()

                    if (cloudProfiles.length() > 0 ||
                        profiles().length() == 0) {
                        editor.putString("profiles", cloudProfiles.toString())
                    }

                    if (cloudApplications.length() > 0 ||
                        applications().length() == 0) {
                        editor.putString("applications", cloudApplications.toString())
                    }

                    if (cloudNotices.length() > 0 ||
                        notices().length() == 0) {
                        editor.putString("notifications", cloudNotices.toString())
                    }

                    editor.apply()
                    selectedProfile = 0

                } else {
                    saveCloudData()
                }

                onComplete()
            }
            .addOnFailureListener {
                Toast.makeText(
                    this,
                    "Cloud Load Failed: ${it.message}",
                    Toast.LENGTH_LONG
                ).show()
                onComplete()
            }
    }

    // --------------------------------------------------
    // STARTUP
    // --------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        window.statusBarColor = navy
        window.navigationBarColor = bg

        createNotificationChannel()
        requestNotificationPermission()

        val user = auth.currentUser

        if (user == null) {
            showLogin()
        } else if (
            !user.isAnonymous &&
            !user.isEmailVerified
        ) {
            showVerification()
        } else {
            loadCloudData {
                showHome()
                scheduleMonitoring()
            }
        }
    }

    private fun scheduleMonitoring() {
        // NoticeWorker will be added in the next step.
        // Default periodic background interval: 15 minutes.
        NoticeWorker.schedule(this, 15)
    }

    // --------------------------------------------------
    // NOTIFICATIONS
    // --------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "ali_job_notices",
                "Job Notices & Results",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Job examination and result alerts"
            }

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermission() {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }
    }

    private fun addNotice(
        title: String,
        message: String,
        url: String,
        type: String = "NOTICE"
    ) {
        val arr = notices()

        // Prevent duplicate notification entries.
        for (i in 0 until arr.length()) {
            val old = arr.optJSONObject(i) ?: continue
            if (
                old.optString("url") == url &&
                url.isNotBlank()
            ) return
        }

        val item = JSONObject().apply {
            put("title", title)
            put("message", message)
            put("url", url)
            put("type", type)
            put("date", today)
            put("read", "false")
        }

        val updated = JSONArray()
        updated.put(item)

        for (i in 0 until arr.length()) {
            updated.put(arr.getJSONObject(i))
        }

        saveNotices(updated)
        sendSystemNotification(title, message, url)
    }

    private fun sendSystemNotification(
        title: String,
        message: String,
        url: String
    ) {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("notice_url", url)
        }

        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(
            this,
            "ali_job_notices"
        )
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        val manager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        manager.notify(
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            notification
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        val url = intent.getStringExtra("notice_url")
        if (!url.isNullOrBlank()) {
            openExternal(url)
        }
    }

    // --------------------------------------------------
    // DESIGN HELPERS
    // --------------------------------------------------

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, radius: Int = 18): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }
    }

    private fun label(
        value: String,
        size: Float = 14f,
        color: Int = ink,
        bold: Boolean = false
    ): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    }

    private fun space(height: Int) {
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(height)))
    }

    private fun heading(value: String) {
        val t = label(value, 17f, navy, true)
        t.setPadding(dp(2), dp(10), 0, dp(10))
        content.addView(t)
    }

    private fun base(title: String, showNav: Boolean = true) {
        web?.destroy()
        web = null

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(navy, navyLight)
            ).apply {
                cornerRadii = floatArrayOf(
                    0f, 0f, 0f, 0f,
                    dp(22).toFloat(), dp(22).toFloat(),
                    dp(22).toFloat(), dp(22).toFloat()
                )
            }
        }

        header.addView(label("ALI JOB TRACKER", 12f, teal, true))
        header.addView(label(title, 23f, white, true))

        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
        }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(22))
        }

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (showNav) {
            val nav = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setBackgroundColor(white)
                elevation = dp(8).toFloat()
                setPadding(dp(4), dp(5), dp(4), dp(5))
            }

            listOf(
                "⌂\nHome",
                "♙\nProfile",
                "▤\nJobs",
                "◎\nNotices"
            ).forEach { item ->

                val b = TextView(this).apply {
                    text = item
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTextColor(navy)
                    setPadding(dp(2), dp(7), dp(2), dp(7))

                    setOnClickListener {
                        when (item) {
                            "⌂\nHome" -> showHome()
                            "♙\nProfile" -> showProfiles()
                            "▤\nJobs" -> showApplications()
                            else -> showNoticeCenter()
                        }
                    }
                }

                nav.addView(b, LinearLayout.LayoutParams(0, dp(55), 1f))
            }

            root.addView(nav)
        }

        setContentView(root)
    }

    private fun card(title: String, subtitle: String? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(16))
            background = shape(white, 18)
            elevation = dp(2).toFloat()
        }

        box.addView(label(title, 16f, navy, true))

        if (subtitle != null) {
            val sub = label(subtitle, 13f, muted)
            sub.setPadding(0, dp(7), 0, 0)
            box.addView(sub)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(12)
        content.addView(box, lp)
    }

    private fun statCard(title: String, value: String, color: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = shape(white, 16)
            elevation = dp(2).toFloat()
        }

        box.addView(label(value, 27f, color, true))
        box.addView(label(title, 12f, muted, true))

        content.addView(box, LinearLayout.LayoutParams(0, dp(92), 1f))
    }

    private fun action(labelText: String, fn: () -> Unit) {
        val b = TextView(this).apply {
            text = labelText
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(15), dp(14), dp(15))
            background = shape(teal, 14)
            setOnClickListener { fn() }
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(11)
        content.addView(b, lp)
    }

    private fun secondaryAction(labelText: String, fn: () -> Unit) {
        val b = TextView(this).apply {
            text = labelText
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(navy)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = shape(white, 14)
            setOnClickListener { fn() }
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        content.addView(b, lp)
    }

    private fun field(
        title: String,
        value: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText {
        val t = label(title, 13f, ink, true)
        t.setPadding(dp(2), dp(9), dp(2), dp(5))
        content.addView(t)

        val e = EditText(this).apply {
            setText(value)
            textSize = 14f
            isSingleLine = true
            this.inputType = inputType
            setTextColor(ink)
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = shape(white, 12)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(5)
        content.addView(e, lp)
        return e
    }

    private fun passwordField(title: String): EditText =
        field(
            title,
            "",
            InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

    // --------------------------------------------------
    // LOGIN & GUEST
    // --------------------------------------------------

    private fun showLogin() {
        base("Welcome", false)

        card(
            "Your Career Companion",
            "চাকরির আবেদন, পরীক্ষা ও ফলাফল ট্র্যাক করুন।"
        )

        heading("Account Login")

        val email = field("Email Address")
        val password = passwordField("Password")

        action("Login") {
            val e = email.text.toString().trim()
            val p = password.text.toString()

            if (e.isBlank() || p.isBlank()) {
                toast("Email ও Password দিন")
                return@action
            }

            auth.signInWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    val user = auth.currentUser

                    if (user != null && !user.isEmailVerified) {
                        showVerification()
                    } else {
                        loadCloudData {
                            showHome()
                            scheduleMonitoring()
                        }
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Login Failed")
                }
        }

        secondaryAction("Create New Account") {
            showSignup()
        }

        secondaryAction("Continue as Guest") {
            auth.signInAnonymously()
                .addOnSuccessListener {
                    loadCloudData {
                        showHome()
                        scheduleMonitoring()
                    }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Guest Login Failed")
                }
        }

        card(
            "Guest Mode",
            "Guest হিসেবে ব্যবহার করতে পারবেন। পরে Email Account যুক্ত করে তথ্য ধরে রাখতে পারবেন।"
        )
    }

    // --------------------------------------------------
    // EMAIL SIGNUP & VERIFICATION
    // --------------------------------------------------

    private fun showSignup() {
        base("Create Account", false)

        card(
            "Create Your Account",
            "অ্যাকাউন্ট তৈরির পর আপনার ইমেইল যাচাই করতে হবে।"
        )

        val email = field("Email Address")
        val password = passwordField("Password (Minimum 6 Characters)")
        val confirm = passwordField("Confirm Password")

        action("Create Account") {
            val e = email.text.toString().trim()
            val p = password.text.toString()
            val c = confirm.text.toString()

            if (e.isBlank() || p.isBlank() || c.isBlank()) {
                toast("সব তথ্য পূরণ করুন")
                return@action
            }

            if (p.length < 6) {
                toast("Password কমপক্ষে ৬ অক্ষরের হতে হবে")
                return@action
            }

            if (p != c) {
                toast("Password মিলছে না")
                return@action
            }

            auth.createUserWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    auth.currentUser?.sendEmailVerification()
                        ?.addOnSuccessListener {
                            showVerification()
                            toast("Verification Email পাঠানো হয়েছে")
                        }
                        ?.addOnFailureListener {
                            toast("Email পাঠানো যায়নি: ${it.message}")
                            showVerification()
                        }
                }
                .addOnFailureListener {
                    toast(it.message ?: "Account Creation Failed")
                }
        }

        secondaryAction("Back to Login") {
            showLogin()
        }
    }

    private fun showVerification() {
        base("Verify Email", false)

        val email = auth.currentUser?.email ?: ""

        card(
            "Email Verification Required",
            "আপনার Email Address:\n$email\n\n" +
                    "ইমেইলের Inbox অথবা Spam Folder-এ গিয়ে Verification Link খুলুন।"
        )

        action("I Have Verified - Refresh") {
            auth.currentUser?.reload()
                ?.addOnSuccessListener {
                    val user = auth.currentUser

                    if (user?.isEmailVerified == true) {
                        loadCloudData {
                            showHome()
                            scheduleMonitoring()
                        }
                    } else {
                        toast("এখনো Email Verify হয়নি")
                    }
                }
                ?.addOnFailureListener {
                    toast(it.message ?: "Refresh Failed")
                }
        }

        secondaryAction("Resend Verification Email") {
            auth.currentUser?.sendEmailVerification()
                ?.addOnSuccessListener {
                    toast("Verification Email আবার পাঠানো হয়েছে")
                }
                ?.addOnFailureListener {
                    toast(it.message ?: "Email পাঠানো যায়নি")
                }
        }

        secondaryAction("Logout") {
            auth.signOut()
            showLogin()
        }
    }

    // --------------------------------------------------
    // LINK GUEST ACCOUNT TO EMAIL
    // --------------------------------------------------

    private fun showLinkAccount() {
        val user = auth.currentUser ?: return

        if (!user.isAnonymous) {
            toast("আপনার Email Account আগে থেকেই যুক্ত আছে")
            return
        }

        base("Save Guest Account")

        card(
            "Keep Your Guest Data",
            "Email যুক্ত করলে বর্তমান Guest UID ও Cloud Data একই থাকবে।"
        )

        val email = field("Email Address")
        val password = passwordField("Password (Minimum 6 Characters)")

        action("Link Email Account") {
            val e = email.text.toString().trim()
            val p = password.text.toString()

            if (e.isBlank() || p.length < 6) {
                toast("সঠিক Email ও কমপক্ষে ৬ অক্ষরের Password দিন")
                return@action
            }

            val credential = EmailAuthProvider.getCredential(e, p)

            user.linkWithCredential(credential)
                .addOnSuccessListener {
                    auth.currentUser?.sendEmailVerification()
                        ?.addOnSuccessListener {
                            showVerification()
                            toast("Email যুক্ত হয়েছে। এখন Verify করুন।")
                        }
                        ?.addOnFailureListener {
                            toast("Verification Email পাঠানো যায়নি: ${it.message}")
                            showVerification()
                        }
                }
                .addOnFailureListener {
                    toast(
                        "Account Link Failed: ${it.message}\n" +
                                "এই Email আগে ব্যবহৃত হলে আলাদা Account হতে পারে।"
                    )
                }
        }

        secondaryAction("Back") {
            showHome()
        }
    }

    // --------------------------------------------------
    // HOME
    // --------------------------------------------------

    private fun showHome() {
        base("Dashboard")

        val p = profiles().length()
        val a = applications().length()
        val n = notices().length()

        card(
            "স্বাগতম 👋",
            "আপনার চাকরির আবেদন, পরীক্ষার তারিখ ও প্রয়োজনীয় তথ্য এক জায়গায় রাখুন।"
        )

        heading("Your Overview")

        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        content.addView(stats)

        val oldContent = content
        content = stats
        statCard("Profiles", p.toString(), teal)
        statCard("Applications", a.toString(), navy)
        content = oldContent

        space(12)

        card(
            "Notice Center",
            "$n টি Notification সংরক্ষিত আছে। নতুন চাকরির নোটিশ ও ফলাফল এখানে দেখুন।"
        )

        action("🔔  Open Notice Center") {
            showNoticeCenter()
        }

        heading("Quick Access")

        action("＋  নতুন প্রোফাইল যোগ করুন") {
            showAddProfile()
        }

        secondaryAction("＋  নতুন চাকরির আবেদন") {
            showAddApplication()
        }

        secondaryAction("◎  Teletalk Auto Fill") {
            showTeletalk()
        }

        secondaryAction("✦  AI Assistant") {
            showAI()
        }

        heading("Job Applications")

        val arr = applications()

        if (arr.length() == 0) {
            card(
                "এখনো কোনো আবেদন নেই",
                "নতুন চাকরির আবেদন যোগ করলে এখানে দেখা যাবে।"
            )
        } else {
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)

                card(
                    item.optString("organization", "প্রতিষ্ঠান"),
                    "পদ: ${item.optString("post")}\n" +
                            "আবেদনের তারিখ: ${item.optString("applicationDate")}\n" +
                            "পরীক্ষা: ${item.optString("examDate")}\n" +
                            "Status: ${item.optString("status")}"
                )
            }
        }

        heading("Account")

        if (auth.currentUser?.isAnonymous == true) {
            card(
                "Guest Account",
                "আপনি Guest Mode ব্যবহার করছেন। Email যুক্ত করলে Account আরও সহজে পুনরুদ্ধার করতে পারবেন।"
            )

            action("Save Guest Account with Email") {
                showLinkAccount()
            }
        } else {
            card(
                "Verified Account",
                auth.currentUser?.email ?: "Email Account"
            )
        }

        secondaryAction("Logout") {
            auth.signOut()
            showLogin()
        }
    }

    // --------------------------------------------------
    // AI ASSISTANT
    // --------------------------------------------------

    private fun showAI() {
        base("AI Assistant")

        card(
            "Choose Your AI",
            "API Key প্রয়োজন নেই। AI-এর নিজস্ব ওয়েবসাইট খুলবে।"
        )

        val providers = listOf(
            "ChatGPT" to "https://chatgpt.com/",
            "Gemini" to "https://gemini.google.com/",
            "Claude" to "https://claude.ai/",
            "DeepSeek" to "https://chat.deepseek.com/",
            "Microsoft Copilot" to "https://copilot.microsoft.com/",
            "Perplexity" to "https://www.perplexity.ai/"
        )

        providers.forEach {
            secondaryAction("✦  ${it.first}") {
                openExternal(it.second)
            }
        }
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("লিংক খোলা যাচ্ছে না")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // --------------------------------------------------
    // PROFILES
    // --------------------------------------------------

    private fun showProfiles() {
        base("My Profiles")

        val arr = profiles()

        if (arr.length() == 0) {
            card("কোনো প্রোফাইল নেই", "আপনার ব্যক্তিগত তথ্য যোগ করুন।")
        }

        for (i in 0 until arr.length()) {
            val p = arr.getJSONObject(i)

            card(
                p.optString("name", "নাম নেই"),
                "মোবাইল: ${p.optString("mobile")}\n" +
                        "জন্ম তারিখ: ${p.optString("dob")}\n" +
                        "ইমেইল: ${p.optString("email")}"
            )

            secondaryAction(
                if (selectedProfile == i) "✓ Selected Profile"
                else "Select This Profile"
            ) {
                selectedProfile = i
                showProfiles()
            }
        }

        action("＋  নতুন প্রোফাইল যোগ করুন") {
            showAddProfile()
        }
    }

    private fun showAddProfile() {
        base("Add Profile", false)

        val name = field("Applicant Name (English)")
        val bangla = field("আবেদনকারীর নাম (বাংলা)")
        val father = field("Father's Name")
        val mother = field("Mother's Name")
        val dob = field("Date of Birth (DD-MM-YYYY)")
        val mobile = field("Mobile Number")
        val email = field("Email")
        val nid = field("NID / Birth Registration")
        val address = field("Present Address")
        val permanent = field("Permanent Address")

        heading("SSC Information")

        val sscRoll = field("SSC Roll")
        val sscBoard = field("SSC Board")
        val sscYear = field("SSC Passing Year")
        val sscGpa = field("SSC GPA")

        heading("HSC Information")

        val hscRoll = field("HSC Roll")
        val hscBoard = field("HSC Board")
        val hscYear = field("HSC Passing Year")
        val hscGpa = field("HSC GPA")

        action("Save Profile") {
            if (name.text.isBlank() || mobile.text.isBlank()) {
                toast("নাম ও মোবাইল নম্বর দিন")
                return@action
            }

            val obj = JSONObject().apply {
                put("name", name.text.toString())
                put("bangla", bangla.text.toString())
                put("father", father.text.toString())
                put("mother", mother.text.toString())
                put("dob", dob.text.toString())
                put("mobile", mobile.text.toString())
                put("email", email.text.toString())
                put("nid", nid.text.toString())
                put("address", address.text.toString())
                put("permanent", permanent.text.toString())
                put("sscRoll", sscRoll.text.toString())
                put("sscBoard", sscBoard.text.toString())
                put("sscYear", sscYear.text.toString())
                put("sscGpa", sscGpa.text.toString())
                put("hscRoll", hscRoll.text.toString())
                put("hscBoard", hscBoard.text.toString())
                put("hscYear", hscYear.text.toString())
                put("hscGpa", hscGpa.text.toString())
            }

            val arr = profiles()
            arr.put(obj)
            saveProfiles(arr)
            selectedProfile = arr.length() - 1

            toast("প্রোফাইল সংরক্ষণ করা হয়েছে")
            showProfiles()
        }

        secondaryAction("Cancel") {
            showProfiles()
        }
    }

    // --------------------------------------------------
    // APPLICATIONS
    // --------------------------------------------------

    private fun showApplications() {
        base("My Applications")

        val arr = applications()

        if (arr.length() == 0) {
            card("কোনো আবেদন নেই", "চাকরির আবেদন যোগ করুন।")
        }

        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)

            card(
                a.optString("organization", "প্রতিষ্ঠান"),
                "পদ: ${a.optString("post")}\n" +
                        "Application Date: ${a.optString("applicationDate")}\n" +
                        "Roll: ${a.optString("roll")}\n" +
                        "User ID: ${a.optString("userId")}\n" +
                        "Exam: ${a.optString("examDate")}\n" +
                        "Status: ${a.optString("status")}"
            )

            val url = a.optString("url")
            if (url.startsWith("https://")) {
                secondaryAction("Open Official Website") {
                    openExternal(url)
                }
            }

            val noticeUrl = a.optString("noticeUrl")
            if (noticeUrl.startsWith("https://")) {
                secondaryAction("Open Custom Notice Page") {
                    openExternal(noticeUrl)
                }
            }
        }

        action("＋  নতুন আবেদন যোগ করুন") {
            showAddApplication()
        }
    }

    private fun showAddApplication() {
        base("Add Application", false)

        card(
            "Job Information",
            "আবেদনের তারিখ সঠিকভাবে দিন। এর আগের নোটিশ নতুন নোটিশ হিসেবে দেখানো হবে না।"
        )

        val org = field("প্রতিষ্ঠানের নাম")
        val post = field("পদের নাম")
        val url = field("Official Website / Application URL")
        val noticeUrl = field("Custom Notice URL (Optional)")
        val roll = field("Roll Number")
        val uid = field("User ID")
        val applicationDate = field("Application Date (YYYY-MM-DD)", today)
        val exam = field("Exam Date (Optional)")
        val status = field("Status", "Applied")

        action("Save Application") {
            if (
                org.text.isBlank() ||
                post.text.isBlank() ||
                applicationDate.text.isBlank()
            ) {
                toast("প্রতিষ্ঠান, পদ ও আবেদনের তারিখ দিন")
                return@action
            }

            val obj = JSONObject().apply {
                put("organization", org.text.toString().trim())
                put("post", post.text.toString().trim())
                put("url", url.text.toString().trim())
                put("noticeUrl", noticeUrl.text.toString().trim())
                put("roll", roll.text.toString().trim())
                put("userId", uid.text.toString().trim())
                put("applicationDate", applicationDate.text.toString().trim())
                put("examDate", exam.text.toString().trim())
                put("status", status.text.toString().trim())
            }

            val arr = applications()
            arr.put(obj)
            saveApplications(arr)

            toast("আবেদন সংরক্ষণ করা হয়েছে")
            showApplications()
        }

        secondaryAction("Cancel") {
            showApplications()
        }
    }

    // --------------------------------------------------
    // NOTICE CENTER
    // --------------------------------------------------

    private fun showNoticeCenter() {
        base("Notice Center")

        val arr = notices()

        card(
            "Notice & Result History",
            "সর্বশেষ Notification সবার উপরে থাকবে। কোনো নোটিশ খুলতে তার লিংকে চাপ দিন।"
        )

        action("Check Saved Applications") {
            scheduleMonitoring()
            toast("Monitoring Schedule করা হয়েছে")
        }

        if (arr.length() == 0) {
            card(
                "No Notifications Yet",
                "নতুন নোটিশ বা ফলাফল পাওয়া গেলে এখানে দেখা যাবে।"
            )
        }

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue

            val title = item.optString("title", "Job Notice")
            val message = item.optString("message")
            val url = item.optString("url")
            val type = item.optString("type")
            val date = item.optString("date")

            val displayTitle = when (type) {
                "SUCCESS" -> "অভিনন্দন! 🎉 $title"
                "UNSUCCESSFUL" -> "দুঃখিত — $title"
                else -> title
            }

            card(
                displayTitle,
                "$message\n\nতারিখ: $date"
            )

            if (url.startsWith("https://")) {
                secondaryAction("Open Official Notice / Result") {
                    openExternal(url)
                }
            }
        }
    }

    // --------------------------------------------------
    // TELETALK
    // --------------------------------------------------

    private fun showTeletalk() {
        base("Teletalk Auto Fill")

        card(
            "কীভাবে ব্যবহার করবেন?",
            "১. Profile-এ তথ্য সংরক্ষণ করুন।\n" +
                    "২. অফিসিয়াল Teletalk URL দিন।\n" +
                    "৩. ওয়েবসাইট খুলুন।\n" +
                    "৪. Auto Fill চাপুন।\n" +
                    "৫. সব তথ্য যাচাই করে নিজে Submit করুন।"
        )

        val url = field("Official Teletalk Application URL")

        action("Open Teletalk Website") {
            val u = url.text.toString().trim()
            val uri = Uri.parse(u)
            val host = uri.host ?: ""

            if (
                uri.scheme != "https" ||
                !(host == "teletalk.com.bd" ||
                        host.endsWith(".teletalk.com.bd"))
            ) {
                toast("শুধু HTTPS Teletalk official domain ব্যবহার করুন")
                return@action
            }

            openTeletalkWeb(u)
        }
    }

    private fun openTeletalkWeb(url: String) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(14))
            setBackgroundColor(navy)
        }

        header.addView(label("ALI JOB TRACKER", 12f, teal, true))
        header.addView(label("Teletalk Application", 20f, white, true))
        root.addView(header)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(white)
        }

        fun toolButton(text: String, callback: () -> Unit): TextView {
            return TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                setTextColor(navy)
                background = shape(bg, 12)
                setPadding(dp(10), dp(13), dp(10), dp(13))
                setOnClickListener { callback() }
            }
        }

        bar.addView(
            toolButton("Auto Fill") { injectProfile() },
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        bar.addView(
            toolButton("Reload") { web?.reload() },
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(6)
            }
        )

        bar.addView(
            toolButton("Back") {
                web?.destroy()
                web = null
                showTeletalk()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(6)
            }
        )

        root.addView(bar)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val host = request?.url?.host ?: return true

                    return !(host == "teletalk.com.bd" ||
                            host.endsWith(".teletalk.com.bd"))
                }
            }

            loadUrl(url)
        }

        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun injectProfile() {
        val arr = profiles()

        if (arr.length() == 0) {
            toast("আগে একটি Profile তৈরি করুন")
            return
        }

        val idx = selectedProfile.coerceIn(0, arr.length() - 1)
        val p = arr.getJSONObject(idx)

        val data = JSONObject().apply {
            put("name", p.optString("name"))
            put("bangla", p.optString("bangla"))
            put("father", p.optString("father"))
            put("mother", p.optString("mother"))
            put("dob", p.optString("dob"))
            put("mobile", p.optString("mobile"))
            put("email", p.optString("email"))
            put("nid", p.optString("nid"))
            put("address", p.optString("address"))
            put("permanent", p.optString("permanent"))
            put("sscRoll", p.optString("sscRoll"))
            put("sscBoard", p.optString("sscBoard"))
            put("sscYear", p.optString("sscYear"))
            put("sscGpa", p.optString("sscGpa"))
            put("hscRoll", p.optString("hscRoll"))
            put("hscBoard", p.optString("hscBoard"))
            put("hscYear", p.optString("hscYear"))
            put("hscGpa", p.optString("hscGpa"))
        }

        val js = """
            (function(){
              const d = $data;
              const rules = [
                [/applicant.?name|candidate.?name|full.?name/i, d.name],
                [/father.?name/i, d.father],
                [/mother.?name/i, d.mother],
                [/date.?of.?birth|birth.?date|dob/i, d.dob],
                [/mobile|phone|contact/i, d.mobile],
                [/e.?mail/i, d.email],
                [/nid|national.?id/i, d.nid],
                [/present.?address/i, d.address],
                [/permanent.?address/i, d.permanent],
                [/ssc.?roll/i, d.sscRoll],
                [/ssc.?board/i, d.sscBoard],
                [/ssc.?year/i, d.sscYear],
                [/ssc.?gpa/i, d.sscGpa],
                [/hsc.?roll/i, d.hscRoll],
                [/hsc.?board/i, d.hscBoard],
                [/hsc.?year/i, d.hscYear],
                [/hsc.?gpa/i, d.hscGpa]
              ];

              let count = 0;

              document.querySelectorAll('input,textarea,select').forEach(el => {
                const hint = [
                  el.name, el.id, el.placeholder,
                  el.getAttribute('aria-label')
                ].join(' ');

                for (const [re,val] of rules) {
                  if (val && re.test(hint) &&
                      !el.disabled && el.type !== 'file') {

                    if (el.tagName === 'SELECT') {
                      const opt = [...el.options].find(o =>
                        o.text.toLowerCase().includes(val.toLowerCase()) ||
                        o.value.toLowerCase() === val.toLowerCase()
                      );
                      if (opt) el.value = opt.value;
                    } else {
                      el.value = val;
                    }

                    el.dispatchEvent(new Event('input',{bubbles:true}));
                    el.dispatchEvent(new Event('change',{bubbles:true}));
                    count++;
                    break;
                  }
                }
              });

              return count;
            })();
        """.trimIndent()

        web?.evaluateJavascript(js) { result ->
            toast("Auto Fill: $result টি field match হয়েছে। সব তথ্য যাচাই করুন।")
        }
    }

    // --------------------------------------------------
    // BACK BUTTON
    // --------------------------------------------------

    override fun onBackPressed() {
        if (web != null) {
            web?.destroy()
            web = null
            showTeletalk()
        } else if (auth.currentUser == null) {
            showLogin()
        } else {
            showHome()
        }
    }
}
