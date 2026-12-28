# Mirza Worker

Aplikasi Android (Kotlin) klien **PR.SOCIAL Worker API v1**
(dokumentasi resmi: https://api.pr.social/docs/worker).

## Alur resmi API

1. Akun Instagram ditautkan ke API key lewat `POST /accounts/add`.
   Akun yang sudah tertaut ke profil situs pr.social (`on_site`) tidak
   bisa ditautkan ke API key.
2. Layanan dipilih dari `GET /services` (platform + aksi + imbalan).
3. Tugas diambil lewat `GET /getOrder` — satu tugas untuk satu akun,
   berlaku 600 detik.
4. **Follow/like dikerjakan sendiri oleh pemilik akun di Instagram.**
   pr.social tidak mengerjakan follow untuk kita.
5. Selesai dikonfirmasi lewat `GET /check`. Untuk Instagram, imbalan
   dibayar setelah pr.social melihat aksinya (status `on_check`:
   like biasanya beberapa menit, follow bisa beberapa jam).
6. Tugas bisa dilewati dengan `/ignore` atau dilaporkan link rusak
   dengan `/cancel`.

Batas API: 60 permintaan/menit per key, error bisnis datang sebagai
`{"error":"..."}` dengan HTTP 200. Akun Instagram baru harus
terkonfirmasi lewat tugas like pertamanya sebelum menerima follow.

## Keamanan API key

API key **tidak dibundel di APK dan tidak ada di repo ini**. Pengguna
memasukkan key-nya sendiri di aplikasi; key disimpan terenkripsi
dengan kunci Android Keystore di HP.

## Build

CI GitHub Actions membangun APK release arm64 setiap push ke `main`.
Build lokal: `./gradlew assembleRelease` (perlu JDK 17 + Android SDK),
atau `gradle assembleRelease` dengan Gradle 8.7.

Package: `app.mirzaworker`, versi 1.0.0.
