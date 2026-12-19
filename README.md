# WhatsGo Rust

Fork WhatsGo dengan engine diganti dari Go (whatsmeow/gomobile) ke **Rust**
([whatsapp-rust](https://github.com/oxidezap/whatsapp-rust)) — tujuan: APK lebih
enteng, native binary, tanpa runtime Go. UI-nya ditulis ulang minimal pakai
Android framework biasa (tanpa Compose/AndroidX) biar build cepat dan APK kecil.

> Client tidak resmi. Pakai nomor sendiri. Risiko rate-limit/ban ada di semua
> client unofficial berbasis protokol WhatsApp Web.

## Fitur (MVP)

- Login **pairing code** (utama) + QR fallback — tanpa perlu ngetik OTP di app resmi
- Daftar chat, buka chat, kirim & terima pesan teks realtime
- Engine Rust penuh: E2E encrypted (Signal), history sync dari server WA

Belum ada: kirim media/file, status, grup management, call, riwayat persisten
di luar sesi berjalan (pesan ditampilkan dari event yang masuk sesi ini).

## Arsitektur

```
app/            Kotlin (framework UI) + JNI bridge (NativeEngine/NativeEvents)
rust-engine/    Rust cdylib: whatsapp-rust + Tokio, callback JNI ke Kotlin
.github/        GitHub Actions: cargo-ndk -> .so -> Gradle -> APK
```

Event Rust → Kotlin: `onPairCode`, `onQr`, `onConnected`, `onMessage`, `onError`.
Sesi WA tersimpan di SQLite (`whatsgo-rust.db`) di internal storage app.

## Build

Push ke `main` → GitHub Actions build APK (artifact `whatsgo-rust-apk`).

Lokal (butuh JDK 17, Android SDK 35 + NDK 26, Rust):

```bash
cd rust-engine
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o ../app/src/main/jniLibs build --release
cd ..
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Cara masuk

1. Install APK, isi nomor format internasional (`62812…`), klik **Minta pairing code**.
2. Di WA resmi: **Perangkat Tertaut → Tautkan dengan nomor telepon** → masukkan
   kode 8 digit. Atau scan QR yang muncul di app ini.
3. Screenshot/credit: proyek ini terinspirasi WhatsGo
   (https://github.com/adithyanlabs/WhatsGo, GPL-3.0) — lisensi repo ini GPL-3.0.
