# Floating Pet (Android Floating Widget / Overlay)

Aplikasi Android yang menampilkan hewan peliharaan (kucing) **melayang di atas aplikasi lain**
(WhatsApp, YouTube, game, dll) menggunakan `WindowManager` dengan `TYPE_APPLICATION_OVERLAY`.

## Fitur

- Izin overlay `SYSTEM_ALERT_WINDOW` diminta lewat `MainActivity` (mengarahkan ke pengaturan jika belum ada).
- `FloatingPetService` menampilkan karakter melayang (tidak menutupi seluruh layar).
- Karakter bisa **digeser** ke mana saja (drag).
- **Tap** karakter = getar + gelembung teks "Meow!" + animasi memantul.
- Tombol **X** kecil di pojok karakter untuk menutup service.
- **Animasi GIF** didukung: dimuat dengan **Glide 4.16.0** (GIF otomatis bergerak di overlay).
- **Ganti karakter dari galeri**: tombol "Pilih Karakter Baru" membuka Image Picker bawaan
  Android; gambar/GIF yang dipilih disimpan ke internal storage dan path-nya ke
  SharedPreferences. Service selalu cek SharedPreferences dulu, baru fallback ke default
  `res/drawable/pet.png`.

## Izin Galeri

- Android 13+ (API 33+): `READ_MEDIA_IMAGES` (+ `READ_MEDIA_VISUAL_USER_SELECTED` untuk
  akses parsial di Android 14), diminta **dinamis** lewat ActivityResult API.
- Android 12 ke bawah: `READ_EXTERNAL_STORAGE` (dideklarasikan `maxSdkVersion="32"`).
- Image Picker sistem (SAF) sendiri sebenarnya tidak butuh izin — izin di atas dipasang
  sebagai jaring pengaman, dan aplikasi tetap lanjut membuka picker walau izin ditolak.

## Catatan Ganti Aset Default

- Ganti `app/src/main/res/drawable/pet.png` dengan gambar milikmu.
- Jika ingin default berupa animasi `pet.gif`, **hapus dulu `pet.png`** — dua file di
  `drawable` dengan nama resource sama tidak boleh ada bersamaan (error saat build).

## Struktur Proyek

```
FloatingPet/
├── settings.gradle                  # daftar modul
├── build.gradle                     # plugin AGP + Kotlin
├── gradle.properties
├── gradlew / gradlew.bat / gradle/wrapper/
└── app/
    ├── build.gradle                 # konfigurasi modul (namespace, minSdk 24, targetSdk 34)
    └── src/main/
        ├── AndroidManifest.xml      # izin SYSTEM_ALERT_WINDOW + VIBRATE, deklarasi Activity & Service
        ├── java/com/example/floatingpet/
        │   ├── MainActivity.kt      # cek izin overlay + tombol mulai/hentikan
        │   └── FloatingPetService.kt# overlay, drag, tap "Meow", tombol X
        └── res/
            ├── drawable/pet.png     # GAMBAR HEWAN (placeholder, silakan ganti)
            ├── drawable/ic_close.xml, bg_close_btn.xml, bg_meow_bubble.xml
            ├── layout/activity_main.xml, floating_pet_layout.xml
            └── values/strings.xml, colors.xml, themes.xml
```

## Cara Build (Android Studio)

1. Ekstrak folder `FloatingPet`, lalu di Android Studio pilih **File > Open** dan buka folder `FloatingPet`.
   Tunggu Gradle sync selesai (butuh internet saat pertama kali).
2. Jalankan **Run 'app'** pada emulator atau perangkat Android. Saat pertama dibuka, tekan tombol
   "Beri Izin & Tampilkan" lalu aktifkan opsi **"Tampilan di atas aplikasi lain"**.
3. Untuk membuat APK: **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.
   Hasilnya ada di `app/build/outputs/apk/debug/app-debug.apk`.

## Catatan

- Versi: AGP 8.5.2, Gradle 8.7, Kotlin 1.9.24, compileSdk 34, minSdk 24 (Android 7.0+).
  Gunakan Android Studio Hedgehog/Koala/Ladybug (bundled JDK 17 atau 21).
- Di beberapa ROM (mis. MIUI), izin overlay punya halaman pengaturan sendiri
  ("Tampilkan jendela popup"); aktifkan juga di sana jika karakter tidak muncul.
- Karakter melayang tetap terlihat selama proses aplikasi hidup. Jika aplikasi di-swipe dari
  recents dan sistem membunuh proses, buka lagi aplikasinya untuk menampilkan kucing.
