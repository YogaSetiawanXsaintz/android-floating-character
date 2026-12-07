<div align="center">

<img src="app/src/main/res/drawable/pet.png" width="120" alt="Your Friends" />

# 🐱 Your Friends

**Asisten Teman Yang Siap Membantumu Mengudara — bisa diajak ngobrol, mengingatkanmu, dan jalan-jalan sendiri.**

[![Build Android APK](https://github.com/YogaSetiawanXsaintz/android-floating-character/actions/workflows/main.yml/badge.svg)](https://github.com/YogaSetiawanXsaintz/android-floating-character/actions/workflows/main.yml)
![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9.24-7F52FF?logo=kotlin&logoColor=white)
![Target SDK](https://img.shields.io/badge/targetSdk-34-00E5FF)
![AI](https://img.shields.io/badge/Chat%20AI-Z.ai%20%7C%20OpenRouter-00E676)

[📥 Download APK](#-download--instal) · [✨ Fitur](#-fitur) · [🎮 Cara Pakai](#-cara-pakai) · [🤖 Chat AI](#-mengaktifkan-chat-ai)

</div>

---

## 🌟 Apa ini?

**Your Friends** menampilkan karakter (kucing, GIF animasi, atau gambar apa pun pilihanmu) yang **melayang di atas semua aplikasi** — WhatsApp, YouTube, game, browser — tanpa menutupi layar. Karakternya bisa digeser, di-tap, diajak **ngobrol pakai AI**, memberi **pengingat** di jam tertentu, dan sesekali **berjalan atau melompat sendiri** biar terasa hidup.

---

## ✨ Fitur

| | Fitur | Keterangan |
|---|---|---|
| 🪟 | **Melayang di atas aplikasi lain** | Memakai overlay `TYPE_APPLICATION_OVERLAY`, tidak menutupi layar |
| 🖼️ | **Karakter kustom** | Pilih gambar atau **GIF animasi** dari galeri (didukung Glide) |
| 🔊 | **Suara kustom** | Pilih suara `.mp3`/`.wav` sendiri untuk saat karakter di-tap |
| 📏 | **Ukuran bisa diatur** | Slider 50% – 300% |
| ✋ | **Geser bebas** | Drag ke mana saja, tidak bisa keluar layar |
| 😺 | **Tap = "Meow!"** | Getar + gelembung teks + animasi memantul |
| 💬 | **Chat AI** | Tekan lama karakter → ketik pertanyaan → kucing menjawab dengan persona imut |
| 🚶 | **Bergerak sendiri** | Sesekali jalan pelan ke kiri-kanan atau lompat kecil (bisa dimatikan) |
| ⏰ | **Pengingat dari kucing** | Atur jam & teks, mis. *"Meong! Waktunya minum air"* muncul di gelembung |
| 😴 | **Auto-sleep** | 5 menit tidak disentuh → "Zzz…" dan meredup, bangun saat disentuh |
| ⌨️ | **Ramah keyboard** | Karakter otomatis naik di atas keyboard saat mengetik chat |
| ✏️ | **Papan Tulis Bersama** | Punya room berdua? Tekan lama karakter → tab **Papan** → papan coret kecil. Coretan & pesan singkat (mis. *"Beli susu ya pulang kerja"*) muncul di kertas kuning dekat karakter pasangan |
| ♥ | **Notifikasi Rindu** | Tombol hati di bawah karakter → HP pasangan bergetar pola detak jantung, karakternya bangun membawa papan *"Pacarmu kangen nih, jangan diem aja."* |
| 🔋 | **Hemat baterai** | Cek server tiap 5 dtk saat aktif, 15 dtk saat tidur, 20 dtk saat mode hemat daya / baterai ≤20%, 1 menit saat layar mati. Gerak sendiri & animasi GIF berhenti saat tidur, layar mati, atau hemat daya. Coretan dikirim sebagai garis (bukan gambar) agar hemat kuota |
| 🛡️ | **Anti-crash + log error** | Jika terjadi error, detailnya tampil di aplikasi dan bisa disalin |

---

## 📥 Download & Instal

1. Buka tab **[Actions](https://github.com/YogaSetiawanXsaintz/android-floating-character/actions)** → pilih run terbaru yang **hijau ✅**.
2. Unduh **FloatingPet-APK** di bagian **Artifacts** (berupa `.zip`), lalu ekstrak → `app-debug.apk`.
3. Pindahkan ke HP dan instal (izinkan *"Instal dari sumber tidak dikenal"*).

> [!IMPORTANT]
> APK Release dari GitHub Actions menggunakan **kunci tanda tangan permanen** yang disimpan di GitHub Actions Secrets. Jadi, selama kunci tersebut tidak diganti dan APK lama dipasang dari jalur tanda tangan yang sama, versi baru bisa dipasang langsung tanpa uninstall.
>
> **Khusus perpindahan pertama:** jika APK yang sedang terpasang ditandatangani dengan kunci debug/lama yang berbeda, Android tetap meminta uninstall satu kali. Setelah memasang APK Release bertanda tangan permanen, update berikutnya dapat dilakukan langsung tanpa menghapus aplikasi. Jangan menghapus atau mengganti keystore permanen karena update Android membutuhkan sertifikat penandatangan yang sama.

---

## 🎮 Cara Pakai

1. Buka aplikasi → tekan **Tampilkan Karakter** → aktifkan izin **"Tampilan di atas aplikasi lain"**.
2. Karakter muncul melayang. Selamat bermain! 🎉

| Gerakan | Hasil |
|---|---|
| 👆 **Tap** | "Meow!" + getar + suara kustom |
| ✋ **Geser** | Memindahkan karakter |
| ⏳ **Tekan lama** (± 0,4 detik) | Membuka kotak **Chat AI** |
| ❌ **Tombol X** | Menutup karakter |


### 🐱 Pilihan karakter

Di menu utama, bagian **Pilih Tempat Karakter** menyediakan dua pilihan:
- **Gunakan Kucing Bawaan** untuk kembali memakai karakter default aplikasi.
- **Pilih Karakter Milik Saya** untuk mengunggah GIF/PNG/JPG dari galeri. File pilihan tetap disimpan di HP dan bisa dipilih kembali dengan mengunggahnya lagi.

Pilihan mode disimpan terpisah dari file karakter kustom, sehingga memilih kucing bawaan tidak menghapus file karakter yang pernah diunggah. Versi ini menambahkan pemilih mode; model 3D penuh dengan mesh dan animasi 3D khusus masih merupakan tahap pengembangan berikutnya.

### ⏰ Mengatur pengingat
Di menu aplikasi, bagian **Pengingat dari Kucing**:
- **+ Tambah Pengingat** → pilih jam → tulis teksnya → Simpan
- **Ketuk** pengingat untuk mengubah teks/jam · **centang** untuk aktif/nonaktif · **Hapus** untuk menghapus

> [!TIP]
> Pengingat muncul selama karakter sedang tampil di layar.

---

## 🤖 Mengaktifkan Chat AI

Isi di menu aplikasi (disimpan hanya di HP, tidak perlu build ulang):

| Penyedia | Tombol preset | Alamat API | Model gratis |
|---|---|---|---|
| **OpenRouter** | `OpenRouter` | `https://openrouter.ai/api/v1/` | `openrouter/free` |
| **Z.ai** | `Z.ai` | `https://api.z.ai/api/paas/v4/` | `glm-4.7-flash` |

1. Tempel **API key** milikmu.
2. Tekan tombol preset penyedia → **Simpan**.
3. Status berubah menjadi **"Chat AI: AKTIF"** ✅ — tekan lama kucing untuk ngobrol!

<details>
<summary>❓ Arti pesan error di gelembung</summary>

| Pesan | Artinya |
|---|---|
| `HTTP 401` | API key salah |
| `HTTP 404` / `Unknown Model` | Nama model tidak tersedia — ganti model |
| `HTTP 429` | Kuota/batas pemakaian habis, coba lagi nanti |
| `UnknownHostException` | Tidak ada internet |
| `SocketTimeoutException` | Internet lambat / server terlalu lama menjawab |
| `balasan AI kosong` | Server menjawab tanpa isi — coba model lain |

</details>

---

## 🛠️ Build Sendiri

### Lewat GitHub Actions (otomatis)
Setiap push ke branch `main` otomatis membangun APK lewat workflow [`main.yml`](.github/workflows/main.yml). Hasilnya ada di **Actions → Artifacts**.

### Lewat Android Studio
1. **File → Open** → pilih folder proyek, tunggu Gradle sync selesai.
2. **Run 'app'** ke emulator/HP, atau **Build → Build APK(s)**.
3. APK ada di `app/build/outputs/apk/debug/app-debug.apk`.

| Komponen | Versi |
|---|---|
| Android Gradle Plugin | 8.5.2 |
| Gradle | 8.7 |
| Kotlin | 1.9.24 |
| JDK | 17 |
| minSdk / targetSdk | 24 (Android 7.0) / 34 |
| Library | AppCompat, Glide 4.16.0, OkHttp |

---

## 📂 Struktur Proyek

```
android-floating-character/
├── .github/workflows/main.yml        # build APK otomatis
├── build.gradle · settings.gradle    # konfigurasi Gradle
└── app/src/main/
    ├── AndroidManifest.xml           # izin overlay, getar, internet, galeri
    ├── java/com/example/floatingpet/
    │   ├── MainActivity.kt           # menu: karakter, suara, ukuran, Chat AI, gerak, pengingat
    │   ├── FloatingPetService.kt     # karakter melayang, gestur, Chat AI, gerak sendiri, pengingat
    │   └── Reminder.kt               # data & penyimpanan pengingat
    └── res/
        ├── drawable/pet.png          # karakter default (silakan ganti)
        ├── layout/                   # tampilan menu, karakter, kotak chat
        └── values/                   # teks, warna, tema
```

---

## 🧩 Troubleshooting

<details>
<summary>Karakter tidak muncul</summary>

Pastikan izin **"Tampilan di atas aplikasi lain"** aktif. Di beberapa HP (MIUI, ColorOS) ada juga izin **"Tampilkan jendela pop-up"** yang perlu diaktifkan.
</details>

<details>
<summary>Karakter hilang sendiri setelah beberapa lama</summary>

Fitur penghemat baterai HP mungkin mematikan aplikasi. Atur **Baterai → Your Friends → Tanpa batasan**, lalu buka aplikasi lagi.
</details>

<details>
<summary>Kucing tidak bergerak sendiri</summary>

Pastikan tombol **"Kucing bergerak sendiri"** menyala. Kucing juga diam saat sedang tidur (Zzz), saat disentuh, saat chat terbuka, atau saat gelembung tampil. Gerakan pertama muncul sekitar 8–18 detik setelah karakter tampil.
</details>

<details>
<summary>Ingin mengganti karakter default</summary>

Ganti `app/src/main/res/drawable/pet.png`. Untuk GIF (`pet.gif`), hapus dulu `pet.png` — dua file dengan nama resource sama tidak boleh ada bersamaan.
</details>

---

## 🗺️ Rencana Berikutnya

- [ ] Kunci tanda tangan APK tetap (update tanpa uninstall)
- [ ] Notifikasi tetap agar karakter tidak dimatikan sistem
- [ ] Kucing ingat obrolan sebelumnya
- [ ] Halaman Premium + kode aktivasi

---

<div align="center">

Dibuat dengan ❤️ oleh **[YogaSetiawanXsaintz](https://github.com/YogaSetiawanXsaintz)**

*Meong!* 🐾

Test Update Kedua

</div>
