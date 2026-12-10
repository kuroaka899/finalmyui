# Konfigurasi Auto Update MuuiShortlinks

Repository Auto Update sudah diarahkan ke `kuroaka899/finalmyui`.

## Cara menerbitkan update

1. Commit/push perubahan source ke branch `main`. Ini hanya memperbarui source, belum menerbitkan GitHub Release.
2. Pastikan GitHub Actions secrets untuk signing sudah tersedia: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, dan `KEY_PASSWORD`. Gunakan keystore yang SAMA dengan rilis APK yang sedang terpasang agar Android mengizinkan update menimpa aplikasi lama.
3. Buat tag versi baru, misalnya `v2.2.2`, lalu push tag itu ke GitHub. Jangan gunakan ulang tag versi lama.
4. Buka tab Actions dan tunggu workflow selesai. Workflow akan membuat GitHub Release berisi `MuuiShortlinks-release.apk`.
5. Buka aplikasi MuuiShortlinks dan masuk kembali ke layar utama. Pemeriksaan dilakukan saat aplikasi `onResume`; jika belum muncul, pastikan Release berstatus published (bukan draft), memiliki asset `MuuiShortlinks-release.apk`, dan versinya lebih tinggi daripada versi terpasang.

## Contoh perintah Git

```bash
git add .
git commit -m "Update MuuiShortlinks"
git push origin main
git tag v2.2.2
git push origin v2.2.2
```

Catatan: auto-update tidak menginstal APK secara diam-diam. Android tetap meminta persetujuan pemasangan dan izin `Install unknown apps` bila belum diberikan.
