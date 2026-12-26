# Development Rules — AirScroll

## Tech Stack (Wajib)
- Native Android: Kotlin, Jetpack Compose (Material 3), Gradle Kotlin DSL.
- Min SDK: 29 (Android 10), Target SDK: 35.
- Camera: Android CameraX (`ImageAnalysis`, resolusi rendah max 480x360).
- Hand Tracking: Google MediaPipe Tasks Vision (`hand_landmarker.task` di `app/src/main/assets/`).
- Storage: Jetpack DataStore Preferences (jangan pakai Room/SQLite).
- Concurrency: Kotlin Coroutines & StateFlow.

## Prinsip UI (Anti AI-Slop)
- Desain ultra-minimalis, 1 layar utama saja (Single Screen).
- DILARANG menggunakan gradien neon, kartu bertumpuk berlebihan, atau teks pemasaran/filler.
- Gunakan warna solid bersih (Dynamic Color / Dark & Light mode standar Material 3).
- Fitur "Kontrol Suara", "Gestur Tambahan", dan "App Whitelist" cukup tampil sebagai baris non-aktif dengan badge kecil "Coming Soon".

## Performa & Keamanan
- Wajib terapkan Adaptive FPS (Idle 3-4 FPS, Active 12-15 FPS) untuk mencegah HP panas.
- Wajib tutup `ImageProxy` di setiap frame CameraX agar tidak memory leak.
- Wajib terapkan cooldown gestur (default 1200ms) agar tidak terjadi double-scroll.
- Jangan membuat kode dummy/placeholder untuk fungsi inti; tulis implementasi penuh yang bisa langsung di-compile.