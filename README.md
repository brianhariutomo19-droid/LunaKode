# Lcode

Editor kode open source untuk Android (arm64), berbasis
[code-server](https://github.com/coder/code-server) (Code - OSS).

Proyek ini tidak berafiliasi dengan Microsoft.

## Cara kerja

Saat pertama dibuka, aplikasi mengunduh Ubuntu dan code-server, menjalankannya
dengan proot di `127.0.0.1`, lalu menampilkannya di WebView.
Ekstensi berasal dari Open VSX.

## Status

Versi 0.1, percobaan awal. Masih dalam pengujian di perangkat.

## Komponen pihak ketiga

- proot (GPL-2.0): https://github.com/termux/proot
- talloc (LGPL-3.0): https://talloc.samba.org
- libandroid-shmem (BSD-3-Clause): https://github.com/termux/libandroid-shmem
- Paket build Termux: https://github.com/termux/termux-packages
- code-server (MIT): https://github.com/coder/code-server
- Ubuntu Base: https://ubuntu.com

Kode Lcode sendiri berlisensi MIT.

## Tips

- `run file.cpp` untuk menjalankan C, C++, Python, atau JavaScript, termasuk file di `/mnt`.
- Pengaturan layar: tombol Pengaturan di notifikasi, atau Ctrl+Alt+S.
