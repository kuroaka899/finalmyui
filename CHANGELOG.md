# Changelog — MuuiShortlinks

## [2.2.3] - 2026-12-11

### Fixed
- Memperbaiki bypass SFL, Linkvertise, dan provider lain yang gagal dengan pesan "Tautan tidak dapat diproses saat ini. Silakan coba lagi."
- Sesi server bypass (cookie + token CSRF) kini sekali pakai. Sebelumnya sesi yang sama dipakai ulang sampai 8 menit, padahal token CSRF server berputar setiap permintaan sehingga permintaan berikutnya ditolak.
- Percobaan ulang kini selalu memakai sesi baru. Sebelumnya, saat server membalas "tidak dapat diproses", 3 percobaan ulang memakai sesi lama yang sama sehingga pasti gagal lagi.
- Cookie dari respons redirect kini ikut disimpan, dan permintaan POST tidak lagi berubah menjadi GET saat terjadi redirect (sebelumnya dikerjakan otomatis oleh HttpURLConnection yang membuang cookie perantara).
- Sesi baru diberi jeda singkat sebelum dipakai dan sesi berikutnya disiapkan di latar belakang setiap selesai bypass.
- Link hasil tidak lagi salah mengambil aset situs (font, CDN, skema XML) atau link asal yang digemakan server sebagai tujuan.
- Respons error dari server tidak lagi dipungut linknya sebagai hasil, langsung dilaporkan sebagai gagal.
- Parser tantangan Royal-Guard pada RIP resolver kini toleran terhadap perubahan urutan atribut dan tanda kutip.

### Improved
- Alasan gagal dari server utama dan server cadangan sekarang sama-sama ditampilkan, tidak lagi hanya error pertama.
- Pesan error lebih jelas untuk kasus diblokir Cloudflare, sesi ditolak (CSRF), server sibuk (429), server bermasalah (5xx), dan gangguan SSL.
- Batas waktu total tahap server utama (70 detik) agar server cadangan tetap sempat dicoba.
- Percobaan RIP resolver ditambah dari 2 menjadi 3 kali.
- Jika tidak ada koneksi internet, aplikasi langsung berhenti tanpa menunggu server cadangan.

## [2.2.2] - 2026-12-11

### Added
- Menambahkan pemilih tema di area kanan atas aplikasi.
- Menyediakan tiga tema: Cherry Pink, Midnight Blue, dan Emerald Green.
- Menyimpan pilihan tema secara lokal agar tetap digunakan saat aplikasi dibuka kembali.

### Updated
- Mengarahkan konfigurasi pemeriksaan auto-update ke repository `kuroaka899/finalmyui`.
- Menyiapkan catatan perubahan rilis agar dapat ditampilkan pada popup pembaruan.

## [2.2.1]
- Integrasi penerbitan GitHub Release melalui GitHub Actions.
- Pemeriksaan versi aplikasi melalui GitHub Releases.
