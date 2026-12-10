
package com.ali.jobtracker

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("ali_job_tracker", MODE_PRIVATE) }
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private val teal = Color.rgb(22, 184, 166)
    private val dark = Color.rgb(16, 24, 39)
    private val ink = Color.rgb(31, 41, 55)
    private var selectedProfile = 0

    private fun profiles(): JSONArray = try { JSONArray(prefs.getString("profiles", "[]")) } catch (_: Exception) { JSONArray() }
    private fun applications(): JSONArray = try { JSONArray(prefs.getString("applications", "[]")) } catch (_: Exception) { JSONArray() }
    private fun saveProfiles(a: JSONArray) { prefs.edit().putString("profiles", a.toString()).apply() }
    private fun saveApplications(a: JSONArray) { prefs.edit().putString("applications", a.toString()).apply() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun base(title: String) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(245, 247, 250))
        }
        val header = TextView(this).apply {
            text = "ALI JOB TRACKER\\n$title"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(20, 22, 20, 18)
            setBackgroundColor(dark)
        }
        root.addView(header)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        listOf("Home", "Profile", "Applications", "Teletalk").forEach { label ->
            val b = Button(this).apply {
                text = label
                textSize = 10f
                isAllCaps = false
                setTextColor(ink)
                setOnClickListener {
                    when (label) {
                        "Home" -> showHome()
                        "Profile" -> showProfiles()
                        "Applications" -> showApplications()
                        "Teletalk" -> showTeletalk()
                    }
                }
            }
            nav.addView(b, LinearLayout.LayoutParams(0, 52, 1f))
        }
        root.addView(nav)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 24)
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun card(title: String, subtitle: String? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 14)
            setBackgroundColor(Color.WHITE)
        }
        val t = TextView(this).apply { text = title; textSize = 17f; setTextColor(ink); setTypeface(null, Typeface.BOLD) }
        box.addView(t)
        if (subtitle != null) box.addView(TextView(this).apply {
            text = subtitle; textSize = 13f; setTextColor(Color.DKGRAY); setPadding(0, 6, 0, 0)
        })
        val lp = LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = 12
        content.addView(box, lp)
    }

    private fun action(label: String, fn: () -> Unit) {
        val b = Button(this).apply {
            text = label; isAllCaps = false; setTextColor(Color.WHITE); setBackgroundColor(teal)
            setOnClickListener { fn() }
        }
        val lp = LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = 10
        content.addView(b, lp)
    }

    private fun field(label: String, value: String = ""): EditText {
        content.addView(TextView(this).apply { text = label; textSize = 13f; setTextColor(ink); setPadding(2, 8, 2, 4) })
        val e = EditText(this).apply {
            setText(value); textSize = 15f; isSingleLine = true
            setPadding(12, 8, 12, 8)
            setBackgroundColor(Color.WHITE)
        }
        content.addView(e, LinearLayout.LayoutParams(-1, -2))
        return e
    }

    private fun showHome() {
        base("Dashboard")
        val p = profiles().length()
        val a = applications().length()
        card("স্বাগতম", "আপনার চাকরির আবেদন ও পরীক্ষার তথ্য এক জায়গায় রাখুন।")
        card("সংরক্ষিত প্রোফাইল", "$p টি")
        card("আবেদন", "$a টি")
        card("নোটিশ মনিটরিং", "এই সংস্করণে ম্যানুয়াল ট্র্যাকিং চালু। পরবর্তী সংস্করণে সার্ভারভিত্তিক স্বয়ংক্রিয় মনিটরিং যোগ হবে।")
        action("নতুন প্রোফাইল যোগ করুন") { showAddProfile() }
        action("নতুন আবেদন যোগ করুন") { showAddApplication() }
        action("Teletalk Auto Fill খুলুন") { showTeletalk() }
    }

    private fun showProfiles() {
        base("Profiles")
        val arr = profiles()
        if (arr.length() == 0) card("কোনো প্রোফাইল নেই", "প্রথমে আপনার ব্যক্তিগত তথ্য যোগ করুন।")
        for (i in 0 until arr.length()) {
            val p = arr.getJSONObject(i)
            card(p.optString("name", "নাম নেই"), "মোবাইল: ${p.optString("mobile")}\\nজন্ম তারিখ: ${p.optString("dob")}")
            action("এই প্রোফাইল নির্বাচন করুন") { selectedProfile = i; Toast.makeText(this, "প্রোফাইল নির্বাচন করা হয়েছে", Toast.LENGTH_SHORT).show() }
        }
        action("＋ নতুন প্রোফাইল") { showAddProfile() }
    }

    private fun showAddProfile() {
        base("Add Profile")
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
        val sscRoll = field("SSC Roll")
        val sscBoard = field("SSC Board")
        val sscYear = field("SSC Passing Year")
        val sscGpa = field("SSC GPA")
        val hscRoll = field("HSC Roll")
        val hscBoard = field("HSC Board")
        val hscYear = field("HSC Passing Year")
        val hscGpa = field("HSC GPA")
        action("প্রোফাইল সংরক্ষণ করুন") {
            if (name.text.isBlank() || mobile.text.isBlank()) {
                Toast.makeText(this, "নাম ও মোবাইল নম্বর দিন", Toast.LENGTH_LONG).show(); return@action
            }
            val obj = JSONObject().apply {
                put("name", name.text.toString()); put("bangla", bangla.text.toString())
                put("father", father.text.toString()); put("mother", mother.text.toString())
                put("dob", dob.text.toString()); put("mobile", mobile.text.toString())
                put("email", email.text.toString()); put("nid", nid.text.toString())
                put("address", address.text.toString()); put("permanent", permanent.text.toString())
                put("sscRoll", sscRoll.text.toString()); put("sscBoard", sscBoard.text.toString())
                put("sscYear", sscYear.text.toString()); put("sscGpa", sscGpa.text.toString())
                put("hscRoll", hscRoll.text.toString()); put("hscBoard", hscBoard.text.toString())
                put("hscYear", hscYear.text.toString()); put("hscGpa", hscGpa.text.toString())
            }
            val arr = profiles(); arr.put(obj); saveProfiles(arr)
            Toast.makeText(this, "প্রোফাইল সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
            showProfiles()
        }
    }

    private fun showApplications() {
        base("Applications")
        val arr = applications()
        if (arr.length() == 0) card("এখনো আবেদন যোগ করা হয়নি", "চাকরির আবেদন, User ID ও Roll সংরক্ষণ করুন।")
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            card(a.optString("organization"), "পদ: ${a.optString("post")}\\nRoll/User ID: ${a.optString("roll")} / ${a.optString("userId")}\\nপরীক্ষা: ${a.optString("examDate")}")
        }
        action("＋ নতুন আবেদন") { showAddApplication() }
    }

    private fun showAddApplication() {
        base("Add Application")
        val org = field("প্রতিষ্ঠানের নাম")
        val post = field("পদের নাম")
        val url = field("Official Application / Notice URL")
        val roll = field("Roll Number")
        val uid = field("User ID")
        val exam = field("পরীক্ষার তারিখ")
        val status = field("Status (Applied / Admit Card / Exam / Result)")
        action("আবেদন সংরক্ষণ করুন") {
            val arr = applications()
            arr.put(JSONObject().apply {
                put("organization", org.text.toString()); put("post", post.text.toString())
                put("url", url.text.toString()); put("roll", roll.text.toString())
                put("userId", uid.text.toString()); put("examDate", exam.text.toString())
                put("status", status.text.toString())
            })
            saveApplications(arr)
            Toast.makeText(this, "আবেদন সংরক্ষিত হয়েছে", Toast.LENGTH_SHORT).show()
            showApplications()
        }
    }

    private fun showTeletalk() {
        base("Teletalk Auto Fill")
        card("ব্যবহার পদ্ধতি", "১) প্রথমে Profile-এ তথ্য সংরক্ষণ করুন।\\n২) অফিসিয়াল Teletalk আবেদন লিংক দিন।\\n৩) ওয়েবসাইট খুলে Auto Fill চাপুন।\\n৪) সব তথ্য যাচাই করে নিজে Submit করুন।")
        val url = field("Official Teletalk Application URL (https://...teletalk.com.bd)")
        action("ওয়েবসাইট খুলুন") {
            val u = url.text.toString().trim()
            if (!u.startsWith("https://") || !u.contains("teletalk.com.bd")) {
                Toast.makeText(this, "শুধু HTTPS Teletalk official domain ব্যবহার করুন", Toast.LENGTH_LONG).show()
                return@action
            }
            openTeletalkWeb(u)
        }
    }

    private fun openTeletalkWeb(url: String) {
        base("Teletalk Form")
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val fill = Button(this).apply { text = "Auto Fill"; isAllCaps = false; setOnClickListener { injectProfile() } }
        val refresh = Button(this).apply { text = "Reload"; isAllCaps = false; setOnClickListener { web?.reload() } }
        bar.addView(fill, LinearLayout.LayoutParams(0, -2, 1f)); bar.addView(refresh, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(bar)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val host = request?.url?.host ?: return true
                    return !(host == "teletalk.com.bd" || host.endsWith(".teletalk.com.bd"))
                }
            }
            loadUrl(url)
        }
        content.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    private var web: WebView? = null

    private fun injectProfile() {
        val arr = profiles()
        if (arr.length() == 0) {
            Toast.makeText(this, "আগে একটি Profile তৈরি করুন", Toast.LENGTH_LONG).show(); return
        }
        val idx = selectedProfile.coerceIn(0, arr.length() - 1)
        val p = arr.getJSONObject(idx)
        val data = JSONObject().apply {
            put("name", p.optString("name")); put("bangla", p.optString("bangla"))
            put("father", p.optString("father")); put("mother", p.optString("mother"))
            put("dob", p.optString("dob")); put("mobile", p.optString("mobile"))
            put("email", p.optString("email")); put("nid", p.optString("nid"))
            put("address", p.optString("address")); put("permanent", p.optString("permanent"))
            put("sscRoll", p.optString("sscRoll")); put("sscBoard", p.optString("sscBoard"))
            put("sscYear", p.optString("sscYear")); put("sscGpa", p.optString("sscGpa"))
            put("hscRoll", p.optString("hscRoll")); put("hscBoard", p.optString("hscBoard"))
            put("hscYear", p.optString("hscYear")); put("hscGpa", p.optString("hscGpa"))
        }
        val encoded = data.toString()
        val js = """
            (function(){
              const d = $encoded;
              const rules = [
                [/applicant.?name|candidate.?name|full.?name/i, d.name],
                [/father.?name/i, d.father], [/mother.?name/i, d.mother],
                [/date.?of.?birth|birth.?date|dob/i, d.dob],
                [/mobile|phone|contact/i, d.mobile], [/e.?mail/i, d.email],
                [/nid|national.?id/i, d.nid],
                [/present.?address/i, d.address], [/permanent.?address/i, d.permanent],
                [/ssc.?roll/i, d.sscRoll], [/ssc.?board/i, d.sscBoard],
                [/ssc.?year/i, d.sscYear], [/ssc.?gpa/i, d.sscGpa],
                [/hsc.?roll/i, d.hscRoll], [/hsc.?board/i, d.hscBoard],
                [/hsc.?year/i, d.hscYear], [/hsc.?gpa/i, d.hscGpa]
              ];
              let count=0;
              document.querySelectorAll('input,textarea,select').forEach(el=>{
                const hint=[el.name,el.id,el.placeholder,el.getAttribute('aria-label')].join(' ');
                for(const [re,val] of rules){
                  if(val && re.test(hint) && !el.disabled && el.type!=='file'){
                    if(el.tagName==='SELECT'){
                      const opt=[...el.options].find(o=>o.text.toLowerCase().includes(val.toLowerCase()) || o.value.toLowerCase()===val.toLowerCase());
                      if(opt) el.value=opt.value;
                    } else { el.value=val; }
                    el.dispatchEvent(new Event('input',{bubbles:true}));
                    el.dispatchEvent(new Event('change',{bubbles:true}));
                    count++; break;
                  }
                }
              });
              return count;
            })();
        """.trimIndent()
        web?.evaluateJavascript(js) { result ->
            Toast.makeText(this, "Auto Fill সম্পন্ন: $result টি field match হয়েছে। সব তথ্য যাচাই করুন।", Toast.LENGTH_LONG).show()
        }
    }

    override fun onBackPressed() {
        if (::root.isInitialized) showHome() else super.onBackPressed()
    }
}
