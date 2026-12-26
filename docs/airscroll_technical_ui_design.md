# Design Document: AirScroll (Android)

**Status:** Draft v1.0  
**Platform:** Android 10+ (API 29+)  
**Stack:** Kotlin, Jetpack Compose (Material 3), CameraX, MediaPipe Tasks Vision, Android AccessibilityService, Jetpack DataStore.

---

## 1. Prinsip Desain (Anti-Bloat & Battery-First)
1. **Satu Layar, Satu Fokus:** Pengguna tidak butuh dashboard rumit. Buka aplikasi, aktifkan, lalu langsung pindah ke TikTok/Reels.
2. **UI Native & Tenang:** Menggunakan *Material 3* dengan *Dynamic Color* (menyesuaikan tema HP) dan dukungan penuh *Dark Mode*. Hindari elemen dekoratif berlebihan, gradien mencolok, atau tombol melayang (*floating button*) besar yang menutupi video.
3. **Zero-Allocation di Hot Path:** Pipeline pemrosesan *frame* kamera harus menghindari alokasi objek berulang agar *Garbage Collector* (GC) tidak memicu *frame drop* dan panas.

---

## 2. Desain UI/UX

### A. Halaman Utama (Single-Screen Control)
Struktur layar dari atas ke bawah:
* **Top Bar:** Nama aplikasi (*AirScroll*) + ikon *Settings* (membuka *Modal Bottom Sheet*, bukan pindah halaman penuh).
* **Hero Control (Tengah):** Satu tombol besar berbentuk *squircle* atau lingkaran dengan animasi *ripple* halus untuk **Start / Stop**.
  * *State Off:* Warna permukaan netral (*Surface Container*), ikon tangan statis, label "Ketuk untuk Mulai".
  * *State On:* Warna aksen (*Primary Container*), indikator status aktif ("Aktif • Menunggu Gestur").
* **Permission Checklist (Kondisional):** Hanya muncul jika izin Kamera atau Aksesibilitas belum diberikan. Begitu semua izin beres, blok ini hilang agar layar tetap bersih.
* **Section "Segera Hadir" (Bawah):** Daftar ringkas bergaya *list item* dengan opasitas 60% dan *chip* kecil `Coming Soon`:
  * *Kontrol Suara* — "Next, Back, Pause lewat suara"
  * *Smart Gestures* — "Like & atur volume"
  * *Auto-Enable per Aplikasi* — "Aktif otomatis saat buka TikTok"

### B. Floating Indicator (Saat Layanan Aktif)
Alih-alih tombol melayang besar, gunakan **Status Dot** minimalis (ukuran `10dp x 10dp`) yang bisa digeser ke sudut atas layar (`WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` — tidak butuh izin overlay tambahan karena menumpang `AccessibilityService`):
* **Abu-abu redup (opasitas 30%):** Mode *Idle* (3–4 FPS, tidak ada tangan).
* **Hijau/Aksen (opasitas 85%):** Tangan terdeteksi (*Active*, 12–15 FPS).
* **Berkedip singkat (Scale up 1.4x):** Gestur *scroll* berhasil dikirim.

### C. Pengaturan (Bottom Sheet)
Hanya 4 kontrol esensial:
1. **Sensitivitas Gestur** (Slider: Rendah — Sedang — Tinggi).
2. **Jeda Antar-Scroll / Cooldown** (Segmented Button: `0.8s` | `1.2s` | `1.8s`).
3. **Kecepatan Swipe** (Segmented Button: `Lembut` | `Normal` | `Cepat`).
4. **Tampilkan Status Dot** (Switch ON/OFF).

---

## 3. Arsitektur Sistem

Seluruh komponen berjalan dalam **satu proses Android** agar komunikasi antara *Camera Service*, *Gesture Engine*, dan *Accessibility Service* memiliki latensi mendekati 0 ms melalui `SharedFlow` in-memory (tanpa *BroadcastReceiver* atau IPC yang berat).

```text
[ UI Layer: Jetpack Compose ]
        │ (Start/Stop & Settings)
        ▼
[ AirScrollController (Singleton / StateFlow) ]
        │
        ├──► [ CameraForegroundService ]
        │         │ (CameraX ImageAnalysis: 320x240)
        │         ▼
        │    [ FrameThrottler (Adaptive FPS + Thermal Guard) ]
        │         │
        │         ▼
        │    [ MediaPipe HandLandmarker (1 Hand, GPU/CPU) ]
        │         │ (Normalized Coordinates x, y)
        │         ▼
        │    [ GestureDetectorEngine (State Machine) ]
        │         │ (Emit: ScrollEvent.UP / DOWN / TAP)
        │         ▼
        └──► [ AirScrollAccessibilityService ]
                  │ (dispatchGesture() -> Smooth Path)
                  ▼
             [ Layar Android (TikTok / Reels / Shorts) ]
```

---

## 4. Pipeline Kamera & Manajemen Panas (Adaptive FPS)

Kunci agar HP tidak cepat panas adalah **tidak membiarkan MediaPipe berjalan di 30 FPS terus-menerus**.

### A. Konfigurasi CameraX
* Gunakan `ImageAnalysis.Builder()` dengan:
  * `setTargetResolution(Size(320, 240))` (atau `480x360` jika perangkat butuh akurasi ekstra).
  * `setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)` agar *frame* lama langsung dibuang jika prosesor sedang sibuk.
  * `setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)` agar bisa langsung dikonversi ke `MPImage` tanpa konversi YUV manual yang lambat.

### B. Logika Adaptive FPS (Frame Throttling)
Sebelum *frame* dikirim ke MediaPipe, `FrameThrottler` mengecek selisih waktu dari *frame* terakhir yang diproses:

| State | Kondisi | Target FPS | Interval Proses |
| :--- | :--- | :--- | :--- |
| **`ACTIVE`** | Tangan terdeteksi dalam 3 detik terakhir | ~12–15 FPS | `70 ms` |
| **`IDLE`** | Tidak ada tangan selama > 3 detik | ~3–4 FPS | `300 ms` |
| **`THERMAL_LOW`** | `PowerManager.currentThermalStatus >= MODERATE` | ~6 FPS | `160 ms` |
| **`PAUSED`** | Layar mati (`ACTION_SCREEN_OFF`) atau kamera dipakai app lain | 0 FPS | Kamera dilepas (*unbind*) |

---

## 5. Algoritma Deteksi Gestur (Anti Double-Scroll)

Masalah paling umum pada kontrol gestur adalah *double-scroll*: saat pengguna melambaikan tangan ke atas untuk *scroll*, tangan yang turun kembali ke posisi santai malah terbaca sebagai *swipe down*.

### Solusi: Sliding Window + Cooldown Lock
1. **Titik Jangkar (Anchor Point):** Gunakan koordinat $y$ dari **Landmark 9 (Middle Finger MCP)** atau rata-rata Landmark 0 (Wrist) & 9. Titik ini paling stabil dibanding ujung jari.
2. **Buffer Gerakan:** Simpan riwayat posisi $(y, t)$ dalam jendela waktu **300 ms** terakhir.
3. **Trigger Condition:**
   * Hitung perpindahan $\Delta y = y_{\text{sekarang}} - y_{\text{awal}}$ dalam jendela 300 ms.
   * Jika $|\Delta y| > \text{threshold}$ (default `0.18` dari tinggi frame, dapat diatur via Sensitivitas):
     * $\Delta y < -\text{threshold}$ (gerak ke atas di kamera) $\rightarrow$ Emit **`SCROLL_NEXT`** (*Swipe Up*).
     * $\Delta y > +\text{threshold}$ (gerak ke bawah di kamera) $\rightarrow$ Emit **`SCROLL_PREV`** (*Swipe Down*).
4. **Cooldown State (Kunci Anti-Balik):**
   * Segera setelah event dikirim, mesin masuk ke state **`COOLDOWN`** selama `1.2 detik` (sesuai pengaturan).
   * Selama `COOLDOWN`, seluruh riwayat koordinat dikosongkan dan gerakan tangan kembali ke posisi semula diabaikan sepenuhnya.

---

## 6. Simulasi Scroll Halus (`AccessibilityService`)

Agar *scroll* di TikTok, Reels, dan Shorts terasa natural seperti geseran jari manusia:

* **Zona Aman (Safe Zone):** Jangan menyentuh pinggir kanan (ada tombol Like/Comment/Share) atau terlalu dekat tepi atas/bawah (bisa memicu *Notification Shade* atau *System Navigation*).
  * Posisi $X$: `45%` dari lebar layar (sedikit di kiri tengah, bebas dari tombol interaksi).
  * *Swipe Up (Next):* Dari $Y = 75\%$ ke $Y = 25\%$ tinggi layar.
  * *Swipe Down (Prev):* Dari $Y = 25\%$ ke $Y = 75\%$ tinggi layar.
* **Durasi & Kurva:**
  * *Cepat:* `200 ms` | *Normal:* `300 ms` | *Lembut:* `420 ms`.
  * Gunakan `Path.quadTo()` dengan sedikit lengkungan mikro ($\pm 15\text{px}$ di sumbu $X$) agar tidak terdeteksi sebagai input sintetis kaku dan menghasilkan inersia *fling* yang mulus di RecyclerView/ViewPager2.

---

## 7. Struktur Folder Proyek (Kotlin)

Struktur datar (*flat-by-feature*) agar mudah dinavigasi dan tidak *over-engineered*:

```text
com.airscroll.app/
├── AirScrollApp.kt                 # Application class & Dependency container ringan
├── MainActivity.kt                 # Single-activity host untuk Compose UI
├── data/
│   └── UserPreferencesRepo.kt      # Jetpack DataStore (sensitivitas, cooldown, speed)
├── engine/
│   ├── HandTracker.kt              # Wrapper MediaPipe HandLandmarker
│   ├── FrameThrottler.kt           # Logika Adaptive FPS & Thermal listener
│   └── GestureDetectorEngine.kt    # State machine deteksi swipe + cooldown
├── service/
│   ├── CameraForegroundService.kt  # CameraX lifecycle + Notifikasi (Pause/Stop)
│   ├── AirScrollAccessibility.kt   # Eksekusi dispatchGesture() + Floating Status Dot
│   └── ServiceBus.kt               # Singleton SharedFlow/StateFlow penghubung service
└── ui/
    ├── theme/                      # Material 3 Dynamic Color & Typography
    ├── HomeScreen.kt               # Tombol utama, Permission card, Coming Soon list
    └── SettingsSheet.kt            # ModalBottomSheet pengaturan
```

---

## 8. Penanganan Edge Cases Penting

1. **Pengguna membuka aplikasi Kamera / Video Call:**  
   CameraX akan memicu *error callback* (`CAMERA_IN_USE`). `CameraForegroundService` harus menangkap ini, otomatis masuk ke state `PAUSED`, dan mengubah notifikasi menjadi *"Dijeda (Kamera sedang digunakan)"* dengan tombol **Lanjutkan**.
2. **Layar Terkunci / Mati:**  
   Daftarkan `BroadcastReceiver` untuk `ACTION_SCREEN_OFF` dan `ACTION_USER_PRESENT`. Saat layar mati, langsung *unbind* kamera untuk menghemat 100% daya kamera & AI.
3. **Orientasi Landscape:**  
   Sesuaikan koordinat `dispatchGesture()` secara dinamis menggunakan `WindowMetrics` saat ini agar *swipe* tetap akurat jika pengguna memutar layar.
4. **Kesiapan Fitur "Coming Soon" (Voice Command):**  
   Di fase 2 nanti, `VoiceCommandEngine` cukup menembakkan event yang sama (`ScrollEvent.NEXT`, `ScrollEvent.PREV`) ke `ServiceBus`, sehingga `AirScrollAccessibility` tidak perlu diubah sama sekali.