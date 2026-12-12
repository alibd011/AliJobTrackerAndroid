
package com.ali.jobtracker

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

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

    // LOCAL DATA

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

    private fun saveProfiles(a: JSONArray) {
        prefs.edit().putString("profiles", a.toString()).apply()
        saveCloudData()
    }

    private fun saveApplications(a: JSONArray) {
        prefs.edit().putString("applications", a.toString()).apply()
        saveCloudData()
    }

    // FIREBASE CLOUD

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
            "applications" to jsonToList(applications())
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

                    prefs.edit()
                        .putString("profiles", cloudProfiles.toString())
                        .putString("applications", cloudApplications.toString())
                        .apply()

                    selectedProfile = 0

                    Toast.makeText(
                        this,
                        "Cloud Data Loaded",
                        Toast.LENGTH_SHORT
                    ).show()

                } else {
                    // First login: upload existing local data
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

    // ACTIVITY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        db = FirebaseFirestore.getInstance()

        window.statusBarColor = navy
        window.navigationBarColor = bg

        if (auth.currentUser != null) {
            loadCloudData {
                showHome()
            }
        } else {
            showLogin()
        }
    }

    // DESIGN HELPERS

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

        val titleView = label(title, 23f, white, true)
        titleView.setPadding(0, dp(7), 0, 0)
        header.addView(titleView)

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
                "◎\nTeletalk"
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
                            else -> showTeletalk()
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

    private fun field(title: String, value: String = ""): EditText {
        val t = label(title, 13f, ink, true)
        t.setPadding(dp(2), dp(9), dp(2), dp(5))
        content.addView(t)

        val e = EditText(this).apply {
            setText(value)
            textSize = 14f
            isSingleLine = true
            setTextColor(ink)
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = shape(white, 12)
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(5)
        content.addView(e, lp)
        return e
    }

    private fun passwordField(title: String): EditText {
        val e = field(title)
        e.inputType =
            InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_PASSWORD
        return e
    }

    // LOGIN

    private fun showLogin() {
        base("Welcome", false)

        card(
            "ALI JOB TRACKER",
            "আপনার চাকরির তথ্য নিরাপদে সংরক্ষণ করুন।"
        )

        heading("Account Login")

        val email = field("Email Address")
        val password = passwordField("Password")

        action("Login") {
            val e = email.text.toString().trim()
            val p = password.text.toString()

            if (e.isBlank() || p.isBlank()) {
                Toast.makeText(
                    this,
                    "Email ও Password দিন",
                    Toast.LENGTH_SHORT
                ).show()
                return@action
            }

            auth.signInWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    loadCloudData {
                        Toast.makeText(
                            this,
                            "Login Successful",
                            Toast.LENGTH_SHORT
                        ).show()
                        showHome()
                    }
                }
                .addOnFailureListener {
                    Toast.makeText(
                        this,
                        it.message ?: "Login Failed",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        secondaryAction("Create New Account") {
            showSignup()
        }
    }

    // SIGNUP

    private fun showSignup() {
        base("Create Account", false)

        card(
            "Join Ali Job Tracker",
            "একটি অ্যাকাউন্ট তৈরি করে আপনার তথ্য Cloud-এ সংরক্ষণ করুন।"
        )

        val email = field("Email Address")
        val password = passwordField("Password (Minimum 6 Characters)")
        val confirm = passwordField("Confirm Password")

        action("Create Account") {
            val e = email.text.toString().trim()
            val p = password.text.toString()
            val c = confirm.text.toString()

            if (e.isBlank() || p.isBlank() || c.isBlank()) {
                Toast.makeText(
                    this,
                    "সব তথ্য পূরণ করুন",
                    Toast.LENGTH_SHORT
                ).show()
                return@action
            }

            if (p.length < 6) {
                Toast.makeText(
                    this,
                    "Password কমপক্ষে ৬ অক্ষরের হতে হবে",
                    Toast.LENGTH_SHORT
                ).show()
                return@action
            }

            if (p != c) {
                Toast.makeText(
                    this,
                    "Password মিলছে না",
                    Toast.LENGTH_SHORT
                ).show()
                return@action
            }

            auth.createUserWithEmailAndPassword(e, p)
                .addOnSuccessListener {
                    saveCloudData()

                    Toast.makeText(
                        this,
                        "Account Created Successfully",
                        Toast.LENGTH_SHORT
                    ).show()

                    showHome()
                }
                .addOnFailureListener {
                    Toast.makeText(
                        this,
                        it.message ?: "Account Creation Failed",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }

        secondaryAction("Back to Login") {
            showLogin()
        }
    }

    // HOME

    private fun showHome() {
        base("Dashboard")

        val p = profiles().length()
        val a = applications().length()

        card(
            "স্বাগতম 👋",
            "আপনার চাকরির আবেদন, পরীক্ষার তারিখ ও প্রয়োজনীয় তথ্য এক জায়গায় রাখুন।"
        )

        heading("আপনার Dashboard")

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

        space(8)
        heading("AI Assistant")

        card(
            "AI Assistant",
            "ChatGPT, Gemini, Claude, DeepSeek এবং অন্যান্য AI ব্যবহার করুন।"
        )

        action("✦  Open AI Assistant") {
            showAI()
        }

        heading("Job Tracking")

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
                    "পরীক্ষা: ${item.optString("examDate")}\n" +
                    "Status: ${item.optString("status")}"
                )
            }
        }

        card(
            "Cloud Sync",
            "আপনার তথ্য Firebase Cloud-এ সংরক্ষিত হচ্ছে।"
        )

        secondaryAction("Logout") {
            auth.signOut()
            showLogin()
        }
    }

    // AI

    private fun showAI() {
        base("AI Assistant")

        card(
            "Choose Your AI",
            "আপনার পছন্দের AI নির্বাচন করুন। API Key প্রয়োজন নেই।"
        )

        heading("AI Providers")

        val providers = listOf(
            Triple("ChatGPT", "OpenAI", "https://chatgpt.com/"),
            Triple("Gemini", "Google", "https://gemini.google.com/"),
            Triple("Claude", "Anthropic", "https://claude.ai/"),
            Triple("DeepSeek", "DeepSeek", "https://chat.deepseek.com/"),
            Triple("Microsoft Copilot", "Microsoft", "https://copilot.microsoft.com/"),
            Triple("Perplexity", "AI Search", "https://www.perplexity.ai/")
        )

        providers.forEach { provider ->
            secondaryAction(
                "✦  ${provider.first}\n     ${provider.second}"
            ) {
                openExternal(provider.third)
            }
        }

        card(
            "নোট",
            "AI ব্যবহারের জন্য ইন্টারনেট প্রয়োজন। প্রতিটি AI-এর নিজস্ব অ্যাকাউন্ট বা লগইন প্রয়োজন হতে পারে।"
        )
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "লিংক খোলা যাচ্ছে না",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // PROFILES

    private fun showProfiles() {
        base("My Profiles")

        val arr = profiles()

        if (arr.length() == 0) {
            card(
                "কোনো প্রোফাইল নেই",
                "প্রথমে আপনার ব্যক্তিগত তথ্য যোগ করুন।"
            )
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
                if (selectedProfile == i) {
                    "✓ Selected Profile"
                } else {
                    "Select This Profile"
                }
            ) {
                selectedProfile = i
                Toast.makeText(
                    this,
                    "প্রোফাইল নির্বাচন করা হয়েছে",
                    Toast.LENGTH_SHORT
                ).show()
                showProfiles()
            }
        }

        action("＋  নতুন প্রোফাইল যোগ করুন") {
            showAddProfile()
        }
    }

    private fun showAddProfile() {
        base("Add Profile", false)

        card(
            "Personal Information",
            "আপনার সঠিক তথ্য লিখুন।"
        )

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
                Toast.makeText(
                    this,
                    "নাম ও মোবাইল নম্বর দিন",
                    Toast.LENGTH_LONG
                ).show()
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

            Toast.makeText(
                this,
                "প্রোফাইল সংরক্ষণ করা হয়েছে",
                Toast.LENGTH_SHORT
            ).show()

            showProfiles()
        }

        secondaryAction("Cancel") {
            showProfiles()
        }
    }

    // APPLICATIONS

    private fun showApplications() {
        base("My Applications")

        val arr = applications()

        if (arr.length() == 0) {
            card(
                "কোনো আবেদন নেই",
                "চাকরির আবেদন যোগ করে তথ্য সংরক্ষণ করুন।"
            )
        }

        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)

            card(
                a.optString("organization", "প্রতিষ্ঠান"),
                "পদ: ${a.optString("post")}\n" +
                "Roll: ${a.optString("roll")}\n" +
                "User ID: ${a.optString("userId")}\n" +
                "পরীক্ষা: ${a.optString("examDate")}\n" +
                "Status: ${a.optString("status")}"
            )

            if (a.optString("url").startsWith("https://")) {
                secondaryAction("Open Application / Notice") {
                    openExternal(a.optString("url"))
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
            "চাকরির আবেদনের তথ্য সংরক্ষণ করুন।"
        )

        val org = field("প্রতিষ্ঠানের নাম")
        val post = field("পদের নাম")
        val url = field("Official Application / Notice URL")
        val roll = field("Roll Number")
        val uid = field("User ID")
        val exam = field("পরীক্ষার তারিখ")
        val status = field("Status (Applied / Admit Card / Exam / Result)")

        action("Save Application") {
            val arr = applications()

            arr.put(JSONObject().apply {
                put("organization", org.text.toString())
                put("post", post.text.toString())
                put("url", url.text.toString())
                put("roll", roll.text.toString())
                put("userId", uid.text.toString())
                put("examDate", exam.text.toString())
                put("status", status.text.toString())
            })

            saveApplications(arr)

            Toast.makeText(
                this,
                "আবেদন সংরক্ষণ করা হয়েছে",
                Toast.LENGTH_SHORT
            ).show()

            showApplications()
        }

        secondaryAction("Cancel") {
            showApplications()
        }
    }

    // TELETALK

    private fun showTeletalk() {
        base("Teletalk Auto Fill")

        card(
            "কীভাবে ব্যবহার করবেন?",
            "১. প্রথমে Profile-এ তথ্য সংরক্ষণ করুন।\n" +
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
                Toast.makeText(
                    this,
                    "শুধু HTTPS Teletalk official domain ব্যবহার করুন",
                    Toast.LENGTH_LONG
                ).show()
                return@action
            }

            openTeletalkWeb(u)
        }
    }

    private fun openTeletalkWeb(url: String) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            fitsSystemWindows = true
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

        val fill = TextView(this).apply {
            text = "Auto Fill"
            gravity = Gravity.CENTER
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            background = shape(teal, 12)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            setOnClickListener { injectProfile() }
        }

        val refresh = TextView(this).apply {
            text = "Reload"
            gravity = Gravity.CENTER
            setTextColor(navy)
            background = shape(bg, 12)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            setOnClickListener { web?.reload() }
        }

        val back = TextView(this).apply {
            text = "Back"
            gravity = Gravity.CENTER
            setTextColor(navy)
            background = shape(bg, 12)
            setPadding(dp(12), dp(13), dp(12), dp(13))
            setOnClickListener {
                web?.destroy()
                web = null
                showTeletalk()
            }
        }

        bar.addView(fill, LinearLayout.LayoutParams(0, -2, 1f))

        bar.addView(
            refresh,
            LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(6)
            }
        )

        bar.addView(
            back,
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
            Toast.makeText(
                this,
                "আগে একটি Profile তৈরি করুন",
                Toast.LENGTH_LONG
            ).show()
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
                  el.name,
                  el.id,
                  el.placeholder,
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
            Toast.makeText(
                this,
                "Auto Fill: $result টি field match হয়েছে। সব তথ্য যাচাই করুন।",
                Toast.LENGTH_LONG
            ).show()
        }
    }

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
