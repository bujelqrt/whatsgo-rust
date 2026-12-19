package com.whatsgo.rust

/** Callbacks invoked from the Rust engine thread. MainActivity posts them to the UI thread. */
class NativeEvents(
    val onPairCode: (String) -> Unit,
    val onQr: (String) -> Unit,
    val onConnected: () -> Unit,
    val onMessage: (chat: String, sender: String, text: String, fromMe: Boolean) -> Unit,
    val onError: (String) -> Unit,
) {
    fun onPairCode(code: String) = onPairCode.invoke(code)
    fun onQr(data: String) = onQr.invoke(data)
    fun onConnected() = onConnected.invoke()
    fun onMessage(chat: String, sender: String, text: String, fromMe: Boolean) =
        onMessage.invoke(chat, sender, text, fromMe)
    fun onError(msg: String) = onError.invoke(msg)
}

class NativeEngine {
    init {
        System.loadLibrary("whatsgoengine")
    }

    /** phoneNumber empty = already paired, just reconnect. */
    external fun nativeStart(dbPath: String, phoneNumber: String, callback: NativeEvents)

    /** jid: full JID ("62812@s.whatsapp.net" / "123@g.us") or bare phone digits. */
    external fun nativeSend(jid: String, text: String)
}
