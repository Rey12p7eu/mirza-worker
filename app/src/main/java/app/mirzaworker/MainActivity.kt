package app.mirzaworker

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/**
 * Mirza Worker — klien Android untuk PR.SOCIAL Worker API v1.
 *
 * Alur resmi API (https://api.pr.social/docs/worker):
 *  1. Akun Instagram ditautkan ke API key lewat /accounts/add.
 *  2. Tugas diambil lewat /getOrder (satu tugas, berlaku 600 detik).
 *  3. Follow/like DIKERJAKAN SENDIRI oleh pemilik akun di Instagram;
 *     pr.social tidak mengerjakan follow untuk kita.
 *  4. Selesai dikonfirmasi lewat /check; pr.social memeriksa aksi itu
 *     dan membayar setelah terlihat (status on_check untuk Instagram).
 *
 * API key dimasukkan pengguna di aplikasi dan disimpan terenkripsi
 * dengan kunci Android Keystore di HP. Key tidak dibundel di APK.
 */
class MainActivity : Activity() {

    private lateinit var keyInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var serviceInput: EditText
    private lateinit var targetInput: EditText
    private lateinit var statusView: TextView
    private lateinit var taskView: TextView
    private lateinit var logView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView

    private var activeOrderId: Long = -1
    private var activeUrl: String = ""
    private var activeAccount: String = ""
    private var doneCount = 0
    private var targetCount = 0
    private var batchRunning = false
    @Volatile private var busy = false

    private val prefs by lazy { getSharedPreferences("mirza_worker", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val orange = Color.rgb(255, 138, 61)
        val cardBg = Color.rgb(13, 16, 23)
        fun rounded(fill: Int, stroke: Int, radius: Float = 56f, width: Int = 4) =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(fill)
                setStroke(width, stroke)
            }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 64, 56, 64)
            setBackgroundColor(Color.BLACK)
        }
        fun label(text: String) = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(orange)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(8, 40, 8, 12)
        }
        fun input(hint: String, password: Boolean = false, number: Boolean = false) =
            EditText(this).apply {
                this.hint = hint
                setHintTextColor(Color.rgb(140, 148, 163))
                setTextColor(Color.WHITE)
                textSize = 17f
                background = rounded(cardBg, Color.rgb(52, 58, 71), 40f, 3)
                setPadding(40, 34, 40, 34)
                inputType = when {
                    password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    number -> InputType.TYPE_CLASS_NUMBER
                    else -> InputType.TYPE_CLASS_TEXT
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, 20) }
            }
        fun button(text: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
            this.text = text
            textSize = if (primary) 19f else 16f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(if (primary) Color.BLACK else Color.WHITE)
            background = if (primary) rounded(orange, orange, 48f, 0)
                         else rounded(cardBg, Color.rgb(52, 58, 71), 48f, 3)
            setPadding(32, 30, 32, 30)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }
            setOnClickListener { action() }
        }
        fun card(title: String): Pair<LinearLayout, TextView> {
            val body = TextView(this).apply {
                textSize = 16f
                setTextColor(Color.WHITE)
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(cardBg, orange)
                setPadding(48, 44, 48, 44)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 24, 0, 8) }
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 19f
                    setTextColor(orange)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, 0, 0, 16)
                })
                addView(body)
            }
            root.addView(box)
            return box to body
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "PR"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(24, 28, 38), Color.rgb(52, 58, 71), 36f, 3)
            layoutParams = LinearLayout.LayoutParams(150, 150)
        })
        header.addView(TextView(this).apply {
            text = "  Akun"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(header)

        val (progressCard, progressBody) = card("Progres sesi")
        progressText = progressBody.apply {
            text = "0 / 0"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(orange)
            progressBackgroundTintList =
                android.content.res.ColorStateList.valueOf(Color.rgb(28, 33, 45))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 28
            ).apply { setMargins(0, 24, 0, 0) }
        }
        progressCard.addView(progressBar)

        root.addView(label("API key pr.social (prsa_…)"))
        keyInput = input("Tempel API key di sini", password = true)
        root.addView(keyInput)
        root.addView(button("Simpan API key (terenkripsi di HP)") { saveKey() })
        root.addView(button("Hapus API key tersimpan") {
            prefs.edit().remove("key_enc").remove("key_iv").apply()
            keyInput.setText("")
            log("API key tersimpan dihapus.")
        })

        root.addView(label("Username Instagram yang ditautkan ke key"))
        usernameInput = input("mis. namaakun (tanpa @)")
        usernameInput.setText(prefs.getString("username", ""))
        root.addView(usernameInput)
        root.addView(button("Cek koneksi & layanan Instagram") { checkServices() })
        root.addView(button("Lihat akun tertaut, konfirmasi & batas") { checkAccounts() })
        root.addView(button("Tautkan username ini ke key") { linkAccount() })

        root.addView(label("Service ID (terisi otomatis dari cek layanan)"))
        serviceInput = input("Service ID follow Instagram", number = true)
        serviceInput.setText(prefs.getString("service_id", ""))
        root.addView(serviceInput)

        root.addView(label("Target jumlah tugas sesi ini"))
        targetInput = input("mis. 35", number = true)
        targetInput.setText(prefs.getString("target", "35"))
        root.addView(targetInput)

        root.addView(button("Jalankan", primary = true) { startBatch() })
        root.addView(button("Berhenti setelah tugas ini") {
            batchRunning = false
            log("Sesi dihentikan setelah tugas aktif selesai/dilewati.")
        })

        statusView = card("Akun & layanan").second
        taskView = card("Tugas aktif").second.apply { text = "Belum ada tugas." }

        root.addView(button("Buka target di Instagram") {
            if (activeUrl.isBlank()) {
                log("Belum ada tugas aktif.")
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeUrl)))
            }
        })
        root.addView(button("Sudah kukerjakan — konfirmasi (/check)") { confirmTask() })
        root.addView(button("Lewati tugas ini (/ignore)") { releaseTask("/ignore") })
        root.addView(button("Link rusak (/cancel)") { releaseTask("/cancel") })

        logView = card("Catatan").second.apply { textSize = 13f }

        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(root) })
        if (loadKey() != null) {
            statusView.text = "API key tersimpan terenkripsi di HP ini."
        }
    }

    // ---------- penyimpanan key terenkripsi (Android Keystore) ----------

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry("mirza_worker_key", null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                "mirza_worker_key",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun saveKey() {
        val raw = keyInput.text.toString().trim()
        if (!raw.startsWith("prsa_")) {
            log("API key harus diawali prsa_.")
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val enc = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString("key_enc", Base64.encodeToString(enc, Base64.NO_WRAP))
                .putString("key_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
            keyInput.setText("")
            statusView.text = "API key tersimpan terenkripsi di HP ini."
            log("API key disimpan terenkripsi (Android Keystore).")
        } catch (e: Exception) {
            log("Gagal menyimpan key: ${e.message}")
        }
    }

    private fun loadKey(): String? {
        val enc = prefs.getString("key_enc", null) ?: return null
        val iv = prefs.getString("key_iv", null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- HTTP ke Worker API ----------

    private fun api(method: String, path: String, params: Map<String, String> = emptyMap(),
                    body: JSONObject? = null): JSONObject {
        val key = loadKey() ?: throw IllegalStateException("API key belum disimpan.")
        val all = params + ("api_token" to key)
        val qs = all.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = URL("https://api.pr.social/api/v1$path?$qs")
            .openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20000
        conn.readTimeout = 20000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "MirzaWorker/1.0 (Android)")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        // Error bisnis API ini datang sebagai {"error":"..."} dengan HTTP 200.
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            JSONObject().put("error", "http_${conn.responseCode}").put("raw", text.take(200))
        }
    }

    private fun runAsync(block: () -> Unit) {
        if (busy) { log("Masih memproses, tunggu sebentar."); return }
        busy = true
        thread {
            try {
                block()
            } catch (e: Exception) {
                val msg = when (e) {
                    is java.net.UnknownHostException ->
                        "Tidak ada koneksi internet / DNS gagal. Periksa jaringan lalu coba lagi."
                    is java.net.SocketTimeoutException ->
                        "Koneksi ke pr.social timeout. Coba lagi sebentar lagi."
                    is javax.net.ssl.SSLException ->
                        "Koneksi aman (SSL) ke pr.social gagal. Periksa jam/tanggal HP."
                    else -> "Gagal: ${e.message ?: e.javaClass.simpleName}"
                }
                ui { log(msg) }
            } finally {
                busy = false
            }
        }
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    private fun log(msg: String) {
        ui {
            logView.text = (msg + "\n" + logView.text).take(6000)
        }
    }

    private fun describeError(json: JSONObject): String {
        val err = json.optString("error")
        val retry = json.optLong("retry_after", 0)
        val extra = if (retry > 0) " Tunggu $retry detik." else ""
        return when (err) {
            "api_token_invalid" -> "API key ditolak (api_token_invalid). Periksa key di area Developer pr.social."
            "flood" -> "Kena batas kecepatan pr.social (flood).$extra"
            "empty" -> "Tidak ada tugas untuk akun ini sekarang (empty).$extra"
            "account_not_linked" -> "Akun belum tertaut ke key ini. Tautkan dulu."
            "account_not_confirmed" -> "Akun Instagram belum terkonfirmasi; tugas like pertama adalah ujiannya."
            "account_limit" -> "Akun kena batas pace/jam/hari pr.social.$extra"
            "account_paused" -> "Akun diistirahatkan pr.social.$extra"
            "order_not_taken" -> "Tugas sudah kedaluwarsa (600 detik) atau sudah dilepas."
            else -> "Error: $err$extra"
        }
    }

    // ---------- aksi ----------

    private fun checkServices() = runAsync {
        val health = try {
            val conn = URL("https://api.pr.social/api/v1/health")
                .openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "MirzaWorker/1.0 (Android)")
            JSONObject(BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() })
        } catch (e: Exception) {
            JSONObject()
        }
        val json = api("GET", "/services")
        if (json.has("error")) {
            log(describeError(json))
            return@runAsync
        }
        val services = json.optJSONArray("services") ?: JSONArray()
        val lines = StringBuilder()
        lines.append("API sehat: ${health.optBoolean("ok")} versi ${health.optString("version")}\n")
        var followId: Long = -1
        for (i in 0 until services.length()) {
            val s = services.getJSONObject(i)
            if (s.optString("platform") == "instagram") {
                lines.append(
                    "#${s.optLong("service_id")} ${s.optString("name")} " +
                        "(${s.optString("action")}) tersedia ${s.optLong("available")} " +
                        "imbalan $${s.optDouble("reward")}\n"
                )
                if (s.optString("action") == "follow" && followId < 0) {
                    followId = s.optLong("service_id")
                }
            }
        }
        if (lines.toString().lines().size <= 2) lines.append("Tidak ada layanan Instagram untuk key ini.\n")
        ui {
            statusView.text = lines.toString()
            if (followId > 0) {
                serviceInput.setText(followId.toString())
                prefs.edit().putString("service_id", followId.toString()).apply()
            }
        }
        log("Layanan Instagram dimuat.")
    }

    private fun checkAccounts() = runAsync {
        val accounts = api("GET", "/accounts", mapOf("platform" to "instagram", "limit" to "100"))
        if (accounts.has("error")) {
            log(describeError(accounts))
            return@runAsync
        }
        val confirm = api("GET", "/accounts/confirm")
        val limits = api("GET", "/accounts/limits")
        val sb = StringBuilder("Akun tertaut: ${accounts.optLong("total")}\n")
        val arr = accounts.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            sb.append(
                "@${a.optString("username")} ${a.optString("status")} " +
                    "cek=${a.optString("check_status")} tugas=${a.optLong("tasks_completed")}\n"
            )
        }
        sb.append("Konfirmasi: ${confirm.toString().take(400)}\n")
        sb.append("Batas: ${limits.toString().take(400)}")
        ui { statusView.text = sb.toString() }
        log("Akun, konfirmasi, dan batas dimuat. (API tidak menyediakan saldo.)")
    }

    private fun linkAccount() {
        val username = usernameInput.text.toString().trim().removePrefix("@")
        if (username.isBlank()) {
            log("Isi username Instagram dulu.")
            return
        }
        prefs.edit().putString("username", username).apply()
        runAsync {
            val body = JSONObject()
                .put("platform", "instagram")
                .put("usernames", JSONArray().put(username))
            val json = api("POST", "/accounts/add", body = body)
            if (json.has("error")) {
                log(describeError(json))
                return@runAsync
            }
            val onSite = json.optJSONArray("on_site")
            val taken = json.optJSONArray("taken")
            when {
                onSite != null && onSite.length() > 0 ->
                    log("Akun itu sudah tertaut ke profil situs pr.social (on_site), " +
                        "jadi tidak bisa ditautkan ke API key. Pakai akun lain untuk API, " +
                        "atau lepaskan tautan situsnya dulu.")
                taken != null && taken.length() > 0 ->
                    log("Akun itu sedang dipakai key operator lain (taken).")
                else -> log(
                    "Tautkan: ditambah=${json.optLong("added")} " +
                        "sudah_milikmu=${json.optLong("already_yours")} " +
                        "total_aktif=${json.optLong("total_active")}"
                )
            }
        }
    }

    private fun startBatch() {
        targetCount = targetInput.text.toString().toIntOrNull() ?: 0
        if (targetCount <= 0) {
            log("Target jumlah tugas harus lebih dari 0.")
            return
        }
        prefs.edit().putString("target", targetCount.toString()).apply()
        doneCount = 0
        batchRunning = true
        log("Sesi dimulai, target $targetCount tugas. Tiap tugas tetap kamu kerjakan di Instagram.")
        fetchNext()
    }

    private fun fetchNext() {
        val username = usernameInput.text.toString().trim().removePrefix("@")
        val serviceId = serviceInput.text.toString().trim()
        if (username.isBlank() || serviceId.isBlank()) {
            log("Isi username dan Service ID dulu (cek layanan untuk mengisi Service ID).")
            batchRunning = false
            return
        }
        prefs.edit().putString("username", username).putString("service_id", serviceId).apply()
        runAsync {
            val json = api(
                "GET", "/getOrder",
                mapOf("service_id" to serviceId, "account_identity" to username)
            )
            if (json.has("error")) {
                batchRunning = false
                log(describeError(json) + " Sesi berhenti.")
                return@runAsync
            }
            val r = json.optJSONObject("response")
            if (r == null) {
                batchRunning = false
                log("Respons tugas tidak dikenal: ${json.toString().take(200)}")
                return@runAsync
            }
            activeOrderId = r.optLong("id")
            activeUrl = r.optString("url")
            activeAccount = username
            ui {
                taskView.text =
                    "Tugas ${doneCount + 1}/$targetCount — ${r.optString("action")} " +
                        "imbalan $${r.optDouble("reward")}\n$activeUrl\n" +
                        "Berlaku 600 detik. Buka target, kerjakan, lalu konfirmasi."
            }
            log("Tugas diambil: $activeUrl")
        }
    }

    private fun confirmTask() {
        if (activeOrderId < 0) {
            log("Belum ada tugas aktif.")
            return
        }
        val orderId = activeOrderId
        val account = activeAccount
        runAsync {
            val json = api(
                "GET", "/check",
                mapOf("order_id" to orderId.toString(), "account_identity" to account)
            )
            if (json.has("error")) {
                log(describeError(json))
                return@runAsync
            }
            doneCount++
            val status = json.optString("status")
            log(
                "Terkonfirmasi ${doneCount}/$targetCount imbalan $${json.optDouble("reward")}" +
                    if (status == "on_check") " (on_check: dibayar setelah pr.social melihat aksinya)" else ""
            )
            activeOrderId = -1
            activeUrl = ""
            ui {
                taskView.text = "Selesai $doneCount/$targetCount."
                progressText.text = "$doneCount / $targetCount"
                progressBar.progress = if (targetCount > 0) doneCount * 100 / targetCount else 0
            }
            if (batchRunning && doneCount < targetCount) {
                fetchNext()
            } else {
                batchRunning = false
                log("Sesi selesai: $doneCount tugas terkonfirmasi.")
            }
        }
    }

    private fun releaseTask(path: String) {
        if (activeOrderId < 0) {
            log("Belum ada tugas aktif.")
            return
        }
        val orderId = activeOrderId
        val account = activeAccount
        runAsync {
            val json = api(
                "GET", path,
                mapOf("order_id" to orderId.toString(), "account_identity" to account)
            )
            if (json.has("error")) {
                log(describeError(json))
                return@runAsync
            }
            log(if (path == "/ignore") "Tugas dilewati." else "Tugas dilaporkan link rusak.")
            activeOrderId = -1
            activeUrl = ""
            ui { taskView.text = "" }
            if (batchRunning && doneCount < targetCount) fetchNext()
        }
    }
}
