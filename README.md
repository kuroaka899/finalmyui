# MuuiShortlinks

**MuuiShortlinks** — aplikasi Android native (Kotlin, tanpa WebView) untuk *Bypass all link* (SafelinkU, Sub4Unlock, Linkvertise, LootLabs, Lootlink, Lootdest, Work.ink, Lockr.so, AdMaven, Bit.ly, TinyURL, ShrinkMe, MBoost, Ouo, dan layanan lain yang didukung) plus Download All-in-One.

Package: `com.muui.shortlinks`

## Tampilan
- Opening: video `app/src/main/res/raw/opening.mp4` (bisa dilewati dengan tombol "Lewati").
- Animasi bypass / loading: frame dari video di `app/src/main/assets/loading/` (`m_000.webp` ... urut, 12 fps, background transparan).
- Palet warna MUUI ada di `app/src/main/res/values/colors.xml` (`muui_*`), warna yang dipakai UI di bagian "semantik" di file yang sama.

## Bypass di latar belakang + notifikasi
- Bypass dijalankan lewat foreground service (`BypassService`), jadi tetap lanjut walau aplikasi diminimalkan atau ditutup dari layar.
- Saat pertama masuk, aplikasi meminta izin notifikasi (Android 13+).
- Saat bypass berhasil muncul notifikasi imut (kata-kata acak di `res/values/strings.xml`, array `notif_success_titles` / `notif_success_bodies`) dengan tombol **Salin** dan **Buka**, dan suara `res/raw/bypass_success.mp3` ikut diputar (ikut volume notifikasi). Ganti file mp3 itu (nama tetap) kalau mau suara lain.

## Build di GitHub
1. Buat repo baru, lalu upload seluruh isi folder ini (termasuk folder `.github`).
2. Buka tab **Actions** → workflow **Build MuuiShortlinks APK** berjalan otomatis saat push (atau klik *Run workflow*).
3. Setelah hijau, unduh APK dari **Artifacts → MuuiShortlinks-APK** (`MuuiShortlinks-debug.apk` / `MuuiShortlinks-release.apk`).
4. Opsional: push tag `v2.1.0` untuk otomatis membuat GitHub Release berisi APK.

Workflow memakai Gradle 8.7 langsung dari Actions, jadi tidak perlu `gradle-wrapper.jar`.

## Auto Update
- Saat aplikasi dibuka, `UpdateFlow` mengecek `GET /repos/<owner>/<repo>/releases/latest` (repo ditanam otomatis dari `github.repository` oleh workflow, lihat `BuildConfig.GITHUB_REPO`). Repo harus **publik**.
- Kalau tag rilis lebih baru dari `versionName` terpasang, muncul popup wajib update (versi saat ini, versi terbaru, changelog dari isi Release, satu tombol **Update Sekarang**, tanpa opsi menolak).
- Tombol mengunduh asset `*-release.apk` (APK debug diabaikan), memverifikasi package name, versionCode, dan tanda tangan, lalu membuka installer Android.
- Rilis baru: push tag `vMAJOR.MINOR.PATCH` (mis. `v2.2.3`). Workflow memakai tag itu sebagai `versionName`, `versionCode` dihitung otomatis (`2.2.3` -> `20203`), APK ditandatangani keystore dari GitHub Secrets, lalu dipublikasikan di Release.
- **Keystore harus selalu sama** di setiap rilis, dan `applicationId` tetap `com.muui.shortlinks`, kalau tidak Android menolak update.

## Build lokal
Butuh JDK 17 + Android SDK 34 + Gradle 8.7:
```
gradle assembleDebug
```
APK ada di `app/build/outputs/apk/debug/`.


## MuuiShortlinks 2.2.3

- Perbaikan bypass SFL, Linkvertise, dan provider lain yang gagal dengan pesan "Tautan tidak dapat diproses saat ini".
- Sesi server bypass kini sekali pakai, cookie dari redirect ikut tersimpan, dan setiap percobaan ulang memakai sesi baru.
- Alasan gagal dari server utama dan server cadangan sama-sama ditampilkan.
- Rincian lengkap ada di `CHANGELOG.md`.

## MuuiShortlinks 2.2.2

- Menambahkan pemilih tiga tema: Cherry Pink, Midnight Blue, dan Emerald Green.
- Pilihan tema disimpan di perangkat dan diterapkan kembali saat aplikasi dibuka.
- Repository auto-update: `kuroaka899/finalmyui`.
