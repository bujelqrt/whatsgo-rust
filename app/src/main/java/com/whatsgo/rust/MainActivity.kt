package com.whatsgo.rust

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

private data class Msg(val text: String, val fromMe: Boolean)

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val engine = NativeEngine()
    private val chats = LinkedHashMap<String, MutableList<Msg>>() // jid -> messages
    private var activeJid: String? = null
    private var connected = false

    private lateinit var loginBox: LinearLayout
    private lateinit var phoneInput: EditText
    private lateinit var pairCodeView: TextView
    private lateinit var qrView: ImageView
    private lateinit var statusView: TextView
    private lateinit var homeBox: LinearLayout
    private lateinit var chatListView: ListView
    private lateinit var chatBox: LinearLayout
    private lateinit var chatTitle: TextView
    private lateinit var msgListView: ListView
    private lateinit var msgInput: EditText

    private val events = NativeEvents(
        onPairCode = { code -> ui.post { pairCodeView.text = formatCode(code) } },
        onQr = { data -> ui.post { qrView.setImageBitmap(qrBitmap(data)); qrView.visibility = View.VISIBLE } },
        onConnected = {
            ui.post {
                connected = true
                getSharedPreferences("wa", Context.MODE_PRIVATE).edit().putBoolean("paired", true).apply()
                loginBox.visibility = View.GONE
                homeBox.visibility = View.VISIBLE
                refreshChatList()
            }
        },
        onMessage = { chat, _, text, fromMe ->
            ui.post {
                chats.getOrPut(chat) { mutableListOf() }.add(Msg(text, fromMe))
                if (chat == activeJid) refreshMessages() else refreshChatList()
            }
        },
        onError = { e -> ui.post { statusView.text = e } },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildLoginUi()
        buildHomeUi()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(loginBox)
            addView(homeBox)
        })

        val paired = getSharedPreferences("wa", Context.MODE_PRIVATE).getBoolean("paired", false)
        if (paired) {
            statusView.text = "Menghubungkan…"
            engine.nativeStart(dbPath(), "", events)
        }
    }

    private fun dbPath(): String = getDatabasePath("whatsgo-rust.db").apply { parentFile?.mkdirs() }.path

    private fun buildLoginUi() {
        loginBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }
        val title = TextView(this).apply {
            text = "WhatsGo Rust"
            textSize = 28f
            setTextColor(Color.parseColor("#00A884"))
        }
        phoneInput = EditText(this).apply {
            hint = "Nomor WA, cth 62812xxxx"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        val pairBtn = Button(this).apply {
            text = "Minta pairing code"
            setOnClickListener {
                val phone = normalizePhone(phoneInput.text.toString())
                if (phone == null) {
                    statusView.text = "Nomor tidak valid. Pakai format 62812…"
                    return@setOnClickListener
                }
                statusView.text = "Meminta pairing code…\nDi WA resmi: Perangkat Tertaut → Tautkan dengan nomor telepon."
                engine.nativeStart(dbPath(), phone, events)
            }
        }
        pairCodeView = TextView(this).apply {
            textSize = 36f
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 32)
        }
        qrView = ImageView(this).apply { visibility = View.GONE }
        statusView = TextView(this)
        loginBox.addView(title)
        loginBox.addView(phoneInput)
        loginBox.addView(pairBtn)
        loginBox.addView(pairCodeView)
        loginBox.addView(qrView)
        loginBox.addView(statusView)
    }

    private fun buildHomeUi() {
        homeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        chatListView = ListView(this).apply {
            setOnItemClickListener { _, _, pos, _ ->
                val jid = chats.keys.elementAt(pos)
                openChat(jid)
            }
        }
        val newRow = LinearLayout(this)
        val newInput = EditText(this).apply {
            hint = "Nomor baru, cth 62812…"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val newBtn = Button(this).apply {
            text = "Chat"
            setOnClickListener {
                val p = normalizePhone(newInput.text.toString()) ?: return@setOnClickListener
                openChat("$p@s.whatsapp.net")
            }
        }
        newRow.addView(newInput)
        newRow.addView(newBtn)

        chatBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        chatTitle = TextView(this).apply {
            textSize = 18f
            setPadding(24, 24, 24, 24)
            setOnClickListener {
                chatBox.visibility = View.GONE
                refreshChatList()
                activeJid = null
            }
        }
        msgListView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f,
            )
        }
        val sendRow = LinearLayout(this)
        msgInput = EditText(this).apply {
            hint = "Tulis pesan…"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sendBtn = Button(this).apply {
            text = "Kirim"
            setOnClickListener {
                val jid = activeJid ?: return@setOnClickListener
                val text = msgInput.text.toString().trim()
                if (text.isEmpty()) return@setOnClickListener
                engine.nativeSend(jid, text)
                chats.getOrPut(jid) { mutableListOf() }.add(Msg(text, true))
                msgInput.text.clear()
                refreshMessages()
            }
        }
        sendRow.addView(msgInput)
        sendRow.addView(sendBtn)
        chatBox.addView(chatTitle)
        chatBox.addView(msgListView)
        chatBox.addView(sendRow)

        homeBox.addView(newRow)
        homeBox.addView(chatListView)
        homeBox.addView(chatBox)
    }

    private fun openChat(jid: String) {
        activeJid = jid
        chats.getOrPut(jid) { mutableListOf() }
        chatTitle.text = "← ${jid.substringBefore('@')}"
        chatBox.visibility = View.VISIBLE
        refreshMessages()
    }

    private fun refreshChatList() {
        val items = chats.map { (jid, msgs) -> "${jid.substringBefore('@')}\n${msgs.lastOrNull()?.text ?: ""}" }
        chatListView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
    }

    private fun refreshMessages() {
        val items = chats[activeJid].orEmpty().map { if (it.fromMe) "Kamu: ${it.text}" else it.text }
        msgListView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        msgListView.setSelection(items.size - 1)
    }

    private fun normalizePhone(raw: String): String? {
        var p = raw.filter { it.isDigit() }
        if (p.startsWith("0")) p = "62" + p.drop(1)
        return p.takeIf { it.length in 9..15 }
    }

    private fun formatCode(code: String): String =
        if (code.length == 8) "${code.substring(0, 4)}-${code.substring(4)}" else code

    private fun qrBitmap(data: String): Bitmap {
        val size = 640
        val matrix = QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (y in 0 until size) for (x in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        return bmp
    }
}
