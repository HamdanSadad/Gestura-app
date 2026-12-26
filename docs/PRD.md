# Product Requirements Document (PRD): AirScroll (Working Title)

**Versi:** 1.0 (MVP)  
**Platform:** Android (Minimum Android 10 / API 29)  
**Target Distribusi:** Sideload / APK Pribadi (Rilis Play Store bersifat opsional di fase lanjut)

---

## 1. Ringkasan Produk
**AirScroll** adalah aplikasi Android ringan yang memungkinkan pengguna melakukan *scroll* konten video pendek (TikTok, Instagram Reels, YouTube Shorts) tanpa menyentuh layar menggunakan gestur tangan di depan kamera depan. Fokus utama versi MVP adalah kesederhanaan, gerakan *scroll* yang halus (*smooth*), serta efisiensi baterai dan suhu perangkat.

## 2. Masalah & Tujuan
* **Masalah:** Pengguna sering ingin mengganti video saat tangan sedang kotor, basah (makan/memasak), atau saat HP diletakkan di *stand* dari jarak tertentu.
* **Tujuan Produk:**
  1. Menyediakan kontrol *scroll* tanpa sentuh yang simpel (tinggal aktifkan lalu buka media sosial).
  2. Menjaga suhu perangkat tetap stabil dan konsumsi baterai tetap wajar untuk pemakaian santai 30–60 menit.
  3. Menghasilkan animasi *scroll* yang terasa natural dan minim salah deteksi (*false trigger*).

## 3. Target Pengguna & Aplikasi Sasaran
* **Pengguna:** Pengguna Android harian yang mengonsumsi konten video pendek secara *hands-free*.
* **Aplikasi Sasaran Utama:** TikTok, Instagram Reels, YouTube Shorts (pada prinsipnya bekerja di semua aplikasi dengan *vertical feed*).

## 4. Ruang Lingkup Fitur (Scope)

### A. Fitur MVP (Fase 1 — Aktif)
1. **Kontrol Utama Simpel (1-Tap Toggle)**
   * Halaman utama hanya berisi satu tombol besar **Start / Stop AirScroll**, status izin, dan pratinjau singkat gestur.
   * Kontrol cepat (*Pause / Resume / Stop*) langsung dari panel notifikasi Android.
2. **Panduan Izin Awal (Permission Onboarding)**
   * Pengecekan otomatis untuk izin **Kamera**, **Accessibility Service**, dan **Notifikasi/Overlay** dengan tombol pintas langsung ke pengaturan Android.
3. **Engine Deteksi Gestur Tangan**
   * Mendeteksi 1 tangan secara *real-time* di latar belakang melalui kamera depan.
   * Menerjemahkan gerakan tangan menjadi aksi *swipe* layar secara mulus.
4. **Pengaturan Ringkas (Basic Settings)**
   * Sensitivitas deteksi & jeda antar-gestur (*cooldown*, default 1,2 detik agar tidak *double-scroll*).
   * Pilihan kecepatan *swipe* (Normal / Cepat / Lembut).
   * Toggle *Floating Indicator* (titik kecil transparan di sudut layar yang berubah warna saat tangan terdeteksi atau *idle*).
5. **Mode Hemat Baterai & Anti-Panas**
   * *Adaptive FPS* (otomatis turun ke mode *idle* jika tidak ada tangan terdeteksi).
   * *Auto-Pause* saat layar terkunci/mati.
   * *Thermal Protection* (peringatan & penurunan FPS otomatis jika perangkat mulai hangat).

### B. Fitur "Coming Soon" (Fase 2 — Tampil di UI sebagai Placeholder)
Fitur berikut ditampilkan di halaman utama / menu pengaturan dengan badge **"Coming Soon"** (tidak dapat diaktifkan dulu) untuk menunjukkan arah pengembangan:
1. **Kontrol Suara (Voice Command)** — *Coming Soon*
   * Navigasi menggunakan perintah suara singkat (contoh: *"Next"*, *"Back"*, *"Pause"*, *"Like"*).
2. **Gestur Tambahan (Smart Gestures)** — *Coming Soon*
   * Gestur khusus untuk *Like* (double tap), atur volume, atau *mute*.
3. **Auto-Enable per Aplikasi (App Whitelist)** — *Coming Soon*
   * Kamera hanya otomatis menyala saat aplikasi tertentu (misal TikTok) sedang dibuka di layar.

### C. Di Luar Ruang Lingkup (Out of Scope MVP)
* Versi iOS.
* Sistem akun, login, atau penyimpanan cloud.
* Perekaman, penyimpanan, atau pengiriman gambar/video kamera ke server mana pun.

---

## 5. Spesifikasi Gestur MVP

| Gestur Tangan | Aksi di Layar | Catatan Ergonomi & Anti-Salah Deteksi |
| :--- | :--- | :--- |
| **Lambaian / Gerak Tangan ke Atas** | *Swipe Up* (Video Berikutnya) | Harus melewati ambang batas perpindahan vertikal minimum dalam jendela waktu tertentu. |
| **Lambaian / Gerak Tangan ke Bawah** | *Swipe Down* (Video Sebelumnya) | Menggunakan jeda *cooldown* (default 1,2 detik) setelah aksi agar gerakan tangan kembali ke bawah tidak memicu *scroll* balik. |
| **Telapak Tangan Terbuka Diam (Hold 0,8 detik)** *(Opsional MVP)* | *Single Tap* di Tengah Layar (Pause / Play) | Membutuhkan posisi tangan statis agar tidak bentrok dengan gerakan *swipe*. |

---

## 6. Alur Pengguna Utama (User Flow)
1. Pengguna membuka aplikasi **AirScroll**.
2. Jika izin belum lengkap, aplikasi menampilkan daftar izin (Kamera & Aksesibilitas) beserta tombol langsung menuju Pengaturan.
3. Setelah izin aktif, pengguna menekan tombol **Aktifkan**.
4. Layanan berjalan di latar belakang (muncul notifikasi aktif dan *floating dot* kecil).
5. Pengguna berpindah ke aplikasi TikTok / Reels / Shorts dan meletakkan HP.
6. Pengguna menggerakkan tangan di depan kamera -> *floating dot* berkedip -> layar melakukan *scroll* halus ke video berikutnya.
7. Setelah selesai, pengguna menekan **Stop** dari panel notifikasi atau membuka kembali aplikasi.

---

## 7. Kebutuhan Non-Fungsional (NFR)
* **Responsivitas & Kehalusan:** Latensi dari selesainya gestur hingga mulai *scroll* di bawah 200 ms; durasi animasi *swipe* 250–350 ms agar transisi video mulus.
* **Efisiensi Baterai & Suhu:** Pemrosesan kamera menggunakan resolusi rendah (maksimal 480p) dengan *Adaptive FPS* (3–4 FPS saat *idle*, 12–15 FPS saat aktif).
* **Privasi (Privacy-First):** 100% pemrosesan *frame* kamera dilakukan di memori lokal (RAM) secara *real-time*. Tidak ada gambar yang disimpan ke penyimpanan internal maupun dikirim ke internet.
* **Kestabilan:** Aplikasi tidak boleh *crash* jika pengguna membuka aplikasi kamera lain (harus otomatis *pause* saat kamera diambil alih aplikasi lain, lalu bisa diaktifkan lagi).

---

## 8. Kriteria Keberhasilan MVP (Acceptance Criteria)
- [ ] Pengguna dapat menyelesaikan setup izin hingga mulai *scroll* TikTok dalam waktu kurang dari 1 menit.
- [ ] Gestur *scroll* atas dan bawah bekerja mulus di TikTok, Instagram Reels, dan YouTube Shorts.
- [ ] Tidak terjadi *double-scroll* yang tidak disengaja saat tangan kembali ke posisi semula.
- [ ] Pemakaian kontinu selama 30 menit tidak menyebabkan perangkat *overheat* berat atau aplikasi tertutup paksa (*force close*) oleh sistem.
- [ ] Menu fitur **Kontrol Suara** tampil rapi dengan label *Coming Soon* tanpa mengganggu alur utama.