//! Rust engine for WhatsGo-Rust, replacing WhatsGo's Go/gomobile engine.
//! Protocol: whatsapp-rust (pure Rust). Bridge: JNI callbacks into Kotlin.

use std::str::FromStr;
use std::sync::{Arc, Mutex, OnceLock};

use jni::objects::{GlobalRef, JObject, JString, JValue};
use jni::sys::jstring;
use jni::JNIEnv;

use whatsapp_rust::http::UreqHttpClient;
use whatsapp_rust::pair_code::PairCodeOptions;
use whatsapp_rust::prelude::*;
use whatsapp_rust::transport::TokioWebSocketTransportFactory;

static VM: OnceLock<jni::JavaVM> = OnceLock::new();
static CALLBACK: Mutex<Option<GlobalRef>> = Mutex::new(None);
static CLIENT: Mutex<Option<Arc<Client>>> = Mutex::new(None);
static RUNTIME: OnceLock<tokio::runtime::Handle> = OnceLock::new();

fn emit_str(method: &str, value: &str) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread() else { return };
    let guard = CALLBACK.lock().unwrap();
    let Some(cb) = guard.as_ref() else { return };
    let Ok(jstr) = env.new_string(value) else { return };
    if let Ok(obj) = env.new_local_ref(cb.as_obj()) {
        let _ = env.call_method(
            obj,
            method,
            "(Ljava/lang/String;)V",
            &[JValue::Object(&jstr.into())],
        );
    }
}

fn emit_connected() {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread() else { return };
    let guard = CALLBACK.lock().unwrap();
    let Some(cb) = guard.as_ref() else { return };
    if let Ok(obj) = env.new_local_ref(cb.as_obj()) {
        let _ = env.call_method(obj, "onConnected", "()V", &[]);
    }
}

fn emit_message(chat: &str, sender: &str, text: &str, from_me: bool) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread() else { return };
    let guard = CALLBACK.lock().unwrap();
    let Some(cb) = guard.as_ref() else { return };
    let (Ok(c), Ok(s), Ok(t)) = (
        env.new_string(chat),
        env.new_string(sender),
        env.new_string(text),
    ) else {
        return;
    };
    if let Ok(obj) = env.new_local_ref(cb.as_obj()) {
        let _ = env.call_method(
            obj,
            "onMessage",
            "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)V",
            &[
                JValue::Object(&c.into()),
                JValue::Object(&s.into()),
                JValue::Object(&t.into()),
                JValue::Bool(from_me as jni::sys::jboolean),
            ],
        );
    }
}

fn jstring_to_string(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|v| v.into()).unwrap_or_default()
}

#[allow(non_snake_case)]
#[no_mangle]
pub extern "system" fn Java_com_whatsgo_rust_NativeEngine_nativeStart(
    mut env: JNIEnv,
    _this: JObject,
    db_path: JString,
    phone: JString,
    callback: JObject,
) {
    let _ = VM.set(env.get_java_vm().expect("vm"));
    let db_path = jstring_to_string(&mut env, &db_path);
    let phone = jstring_to_string(&mut env, &phone);
    if let Ok(global) = env.new_global_ref(&callback) {
        *CALLBACK.lock().unwrap() = Some(global);
    }

    std::thread::spawn(move || {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build();
        let Ok(runtime) = runtime else {
            emit_str("onError", "Gagal membuat runtime Rust.");
            return;
        };
        let _ = RUNTIME.set(runtime.handle().clone());

        runtime.block_on(async move {
            let backend = match SqliteStore::open(&db_path).await {
                Ok(b) => b,
                Err(e) => {
                    emit_str("onError", &format!("Gagal buka database sesi: {e}"));
                    return;
                }
            };

            let mut builder = Bot::builder()
                .with_backend(backend)
                .with_transport_factory(TokioWebSocketTransportFactory::new())
                .with_http_client(UreqHttpClient::new())
                .with_runtime(TokioRuntime);

            if !phone.is_empty() {
                // Pair code + QR run concurrently; whichever completes first wins.
                builder = builder
                    .with_pair_code(PairCodeOptions {
                        phone_number: phone,
                        show_push_notification: true,
                        ..Default::default()
                    });
            }

            let bot = match builder
                .on_pair_code(|code, _timeout| async move {
                    emit_str("onPairCode", &code);
                })
                .on_qr_code(|code, _timeout| async move {
                    emit_str("onQr", &code);
                })
                .on_connected(|_| async move {
                    emit_connected();
                })
                .on_message(|ctx| async move {
                    let text = ctx.message.text_content().unwrap_or_default().to_string();
                    let chat = ctx.info.source.chat.to_string();
                    let sender = ctx.info.source.sender.to_string();
                    emit_message(&chat, &sender, &text, ctx.info.source.is_from_me);
                })
                .build()
                .await
            {
                Ok(b) => b,
                Err(e) => {
                    emit_str("onError", &format!("Gagal membangun client WA: {e}"));
                    return;
                }
            };

            *CLIENT.lock().unwrap() = Some(bot.client());
            let _ = bot.run().await;
        });
    });
}

#[allow(non_snake_case)]
#[no_mangle]
pub extern "system" fn Java_com_whatsgo_rust_NativeEngine_nativeSend(
    mut env: JNIEnv,
    _this: JObject,
    jid: JString,
    text: JString,
) -> jstring {
    let jid_str = jstring_to_string(&mut env, &jid);
    let text = jstring_to_string(&mut env, &text);

    let target: Option<Jid> = if jid_str.contains('@') {
        Jid::from_str(&jid_str).ok()
    } else {
        let digits: String = jid_str.chars().filter(|c| c.is_ascii_digit()).collect();
        if digits.is_empty() {
            None
        } else {
            Some(Jid::pn(&digits))
        }
    };
    let Some(target) = target else {
        emit_str("onError", "JID tujuan tidak valid.");
        return std::ptr::null_mut();
    };
    let Some(client) = CLIENT.lock().unwrap().clone() else {
        emit_str("onError", "Client WA belum terhubung.");
        return std::ptr::null_mut();
    };
    let Some(handle) = RUNTIME.get().cloned() else {
        emit_str("onError", "Runtime Rust belum jalan.");
        return std::ptr::null_mut();
    };

    handle.spawn(async move {
        if let Err(e) = client.send_text(&target, &text).await {
            emit_str("onError", &format!("Gagal kirim pesan: {e}"));
        }
    });
    std::ptr::null_mut()
}
