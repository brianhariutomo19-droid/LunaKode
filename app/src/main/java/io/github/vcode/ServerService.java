package io.github.vcode;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.Manifest;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.json.JSONArray;
import org.json.JSONObject;

/** Memasang Ubuntu dan code-server, lalu menjalankannya di 127.0.0.1. */
public class ServerService extends Service {
    static volatile String status = "Menyiapkan...";
    static volatile boolean ready;
    static volatile boolean mounted;
    static volatile String password = "";
    static volatile int port;

    private Thread worker;
    private volatile Process server;
    private PowerManager.WakeLock wakeLock;
    private File rootfs;
    private String lastLine = "";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, notification());
        if (intent != null && "restart".equals(intent.getAction()) && worker != null) {
            Thread old = worker;
            if (server != null) server.destroy();
            worker = new Thread(() -> {
                try {
                    old.join(10000);
                } catch (InterruptedException e) {
                    return;
                }
                runAll();
            });
            worker.start();
        } else if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::runAll);
            worker.start();
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                "server", "Server Lcode", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ServerService.class).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent settings = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class).setAction("settings"),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "server")
                .setSmallIcon(R.drawable.icon)
                .setContentTitle("Lcode berjalan")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Matikan", stop).build())
                .addAction(new Notification.Action.Builder(null, "Pengaturan", settings).build())
                .build();
    }

    private void runAll() {
        try {
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vcode:server");
            wakeLock.acquire(60 * 60 * 1000L);
            rootfs = new File(getFilesDir(), "rootfs");
            prepareLibs();
            install();
            serve();
        } catch (Exception e) {
            status = "Gagal: " + e.getMessage() + "\n\n" + lastLine
                    + "\n\nKetuk untuk mencoba lagi.";
        } finally {
            ready = false;
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }
    }

    private void prepareLibs() throws IOException {
        File lib = new File(getFilesDir(), "lib");
        lib.mkdirs();
        new File(getCacheDir(), "proot").mkdirs();
        Files.copy(new File(nativeDir(), "libtalloc.so").toPath(),
                new File(lib, "libtalloc.so.2").toPath(),
                StandardCopyOption.REPLACE_EXISTING);
    }

    private String nativeDir() {
        return getApplicationInfo().nativeLibraryDir;
    }

    private ProcessBuilder proot(List<String> args) {
        List<String> cmd = new ArrayList<>();
        cmd.add(nativeDir() + "/libproot.so");
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", new File(getFilesDir(), "lib") + ":" + nativeDir());
        env.put("PROOT_LOADER", nativeDir() + "/libproot_loader.so");
        env.put("PROOT_TMP_DIR", new File(getCacheDir(), "proot").getPath());
        return pb;
    }

    private List<String> guest(String... command) {
        File projects = new File(getFilesDir(), "projects");
        projects.mkdirs();
        new File(rootfs, "root/projects").mkdirs();
        List<String> a = new ArrayList<>(Arrays.asList(
                "--kill-on-exit", "--link2symlink", "-0", "-r", rootfs.getPath(),
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", projects.getPath() + ":/root/projects",
                "-w", "/root",
                "/usr/bin/env", "-u", "LD_LIBRARY_PATH",
                "HOME=/root", "TMPDIR=/tmp", "LANG=C.UTF-8", "TERM=xterm-256color",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"));
        // Penyimpanan HP muncul di /mnt kalau izinnya diberikan.
        mounted = checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        if (mounted) {
            new File(rootfs, "mnt").mkdirs();
            a.addAll(a.indexOf("-w"), Arrays.asList(
                    "-b", Environment.getExternalStorageDirectory().getPath() + ":/mnt"));
        }
        a.addAll(Arrays.asList(command));
        return a;
    }

    private int run(ProcessBuilder pb) throws Exception {
        Process p = pb.start();
        server = p;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) lastLine = line;
        }
        return p.waitFor();
    }

    private void install() throws Exception {
        File done = new File(getFilesDir(), "installed");
        if (done.exists()) return;

        Properties src = new Properties();
        try (InputStream in = getAssets().open("sources.properties")) {
            src.load(in);
        }
        // Buang sisa pemasangan yang gagal. rm tidak mengikuti symlink.
        run(new ProcessBuilder("/system/bin/rm", "-rf", rootfs.getPath())
                .redirectErrorStream(true));
        rootfs.mkdirs();

        extract("Ubuntu", src.getProperty("ubuntu.url"), src.getProperty("ubuntu.sha256"),
                rootfs);
        File opt = new File(rootfs, "opt");
        opt.mkdirs();
        extract("code-server", src.getProperty("code.url"), src.getProperty("code.sha256"),
                opt);
        // Arsipnya berisi satu folder "code-server-<versi>-linux-arm64".
        File codeDir = new File(opt, "code-server");
        File[] found = opt.listFiles((dir, name) -> name.startsWith("code-server-"));
        if (found == null || found.length != 1 || !found[0].renameTo(codeDir)) {
            throw new IOException("Folder code-server tidak ditemukan");
        }

        if (!new File(rootfs, "usr/bin/env").exists()
                || !new File(codeDir, "bin/code-server").exists()) {
            throw new IOException("Ekstraksi tidak lengkap");
        }
        write(new File(rootfs, "etc/resolv.conf"), "nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        write(new File(rootfs, "etc/hosts"), "127.0.0.1 localhost\n");
        write(new File(rootfs, "etc/apt/apt.conf.d/99vcode"), "APT::Sandbox::User \"root\";\n");

        status = "Memasang Git...";
        // Git boleh gagal (misalnya jaringan putus); editor tetap bisa dipakai.
        run(proot(guest("/bin/sh", "-c",
                "apt-get update && DEBIAN_FRONTEND=noninteractive "
                        + "apt-get install -y git ca-certificates")));
        done.createNewFile();
    }

    private void extract(String name, String url, String sha256, File dest)
            throws Exception {
        File file = new File(getCacheDir(), name + ".tar.gz");
        download(name, url, sha256, file);
        status = "Mengekstrak " + name + "...";
        // Hasil diperiksa lewat keberadaan file, karena tar bisa mengeluh soal hal kecil.
        run(proot(Arrays.asList("--link2symlink", "-0", "/system/bin/tar",
                "-xzf", file.getPath(), "-C", dest.getPath())));
        file.delete();
    }

    private void download(String name, String url, String sha256, File out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(60000);
        if (c.getResponseCode() != 200) {
            throw new IOException("Unduhan " + name + " gagal: HTTP " + c.getResponseCode());
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = c.getContentLengthLong();
        long got = 0;
        try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
                status = "Mengunduh " + name + ": " + (got >> 20) + " / " + (total >> 20) + " MB";
            }
        }
        if (!hex(md.digest()).equalsIgnoreCase(sha256)) {
            out.delete();
            throw new IOException("Checksum " + name + " tidak cocok");
        }
    }

    private void serve() throws Exception {
        SharedPreferences prefs = getSharedPreferences("server", MODE_PRIVATE);
        password = prefs.getString("password", null);
        if (password == null) {
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            password = hex(random);
            prefs.edit().putString("password", password).apply();
        }
        port = freePort(prefs.getInt("port", 0));
        prefs.edit().putInt("port", port).apply();

        installRunner(prefs);
        nameAndroidGroups();
        addRunKey();
        status = "Menyalakan editor...";
        // Kata sandi mencegah aplikasi lain di HP memakai server ini.
        ProcessBuilder pb = proot(guest("/opt/code-server/bin/code-server",
                "--bind-addr", "127.0.0.1:" + port, "--auth", "password",
                "--disable-telemetry", "/root/projects"));
        pb.environment().put("PASSWORD", password);

        Process p = pb.start();
        server = p;
        new Thread(() -> waitReady(p)).start();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) lastLine = line;
        }
        throw new IOException("Server berhenti (kode " + p.waitFor() + ")");
    }

    /** Perintah "run" dan pengaturan Code Runner agar memakai perintah itu. */
    private void installRunner(SharedPreferences prefs) throws IOException {
        File run = new File(rootfs, "usr/local/bin/run");
        run.getParentFile().mkdirs();
        try (InputStream in = getAssets().open("run.sh")) {
            Files.copy(in, run.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        run.setExecutable(true, false);

        if (prefs.getBoolean("runner", false)) return;
        File file = new File(rootfs, "root/.local/share/code-server/User/settings.json");
        try {
            JSONObject settings = file.exists()
                    ? new JSONObject(new String(Files.readAllBytes(file.toPath()),
                            StandardCharsets.UTF_8))
                    : new JSONObject();
            if (!settings.has("code-runner.executorMap")) {
                settings.put("code-runner.executorMap", new JSONObject()
                        .put("c", "run $fullFileName")
                        .put("cpp", "run $fullFileName"));
                settings.put("code-runner.runInTerminal", true);
                write(file, settings.toString(2));
            }
            prefs.edit().putBoolean("runner", true).apply();
        } catch (Exception ignored) {
            // File berisi komentar: jangan diubah.
        }
    }

    /** Beri nama pada grup Android agar Ubuntu tidak mengeluh "cannot find name". */
    private void nameAndroidGroups() throws IOException {
        File file = new File(rootfs, "etc/group");
        if (!file.exists()) return;
        String groups = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        StringBuilder added = new StringBuilder();
        for (String line : Files.readAllLines(new File("/proc/self/status").toPath())) {
            if (!line.startsWith("Groups:")) continue;
            for (String id : line.substring(7).trim().split("\\s+")) {
                if (!id.isEmpty() && !groups.contains(":x:" + id + ":")) {
                    added.append("aid_").append(id).append(":x:").append(id).append(":\n");
                }
            }
        }
        if (added.length() > 0) {
            if (!groups.endsWith("\n")) groups += "\n";
            Files.write(file.toPath(), (groups + added).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Ctrl+Alt+R: simpan file, buka terminal, lalu jalankan dengan perintah "run". */
    private void addRunKey() {
        File file = new File(rootfs, "root/.local/share/code-server/User/keybindings.json");
        try {
            String text = file.exists()
                    ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
                    : "";
            if (text.contains("ctrl+alt+r")) return;
            JSONArray keys = text.trim().isEmpty() ? new JSONArray() : new JSONArray(text);
            JSONArray commands = new JSONArray()
                    .put("workbench.action.files.save")
                    .put("workbench.action.terminal.focus")
                    .put(new JSONObject()
                            .put("command", "workbench.action.terminal.sendSequence")
                            .put("args", new JSONObject().put("text", "run '${file}'\r")));
            keys.put(new JSONObject()
                    .put("key", "ctrl+alt+r")
                    .put("command", "runCommands")
                    .put("args", new JSONObject().put("commands", commands)));
            write(file, keys.toString(2));
        } catch (Exception ignored) {
            // File berisi komentar: jangan diubah.
        }
    }

    private void waitReady(Process p) {
        while (p.isAlive() && !ready) {
            try {
                Thread.sleep(500);
                HttpURLConnection c = (HttpURLConnection)
                        new URL("http://127.0.0.1:" + port + "/healthz").openConnection();
                c.setConnectTimeout(1000);
                c.setReadTimeout(1000);
                if (c.getResponseCode() == 200) ready = true;
                c.disconnect();
            } catch (Exception ignored) {
                // Server belum siap.
            }
        }
    }

    private static int freePort(int preferred) throws IOException {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        if (preferred > 0) {
            try (ServerSocket s = new ServerSocket(preferred, 1, local)) {
                return preferred;
            } catch (IOException ignored) {
                // Port dipakai, cari yang lain.
            }
        }
        try (ServerSocket s = new ServerSocket(0, 1, local)) {
            return s.getLocalPort();
        }
    }

    private static void write(File file, String text) throws IOException {
        file.getParentFile().mkdirs();
        Files.deleteIfExists(file.toPath());
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    @Override
    public void onDestroy() {
        ready = false;
        status = "Server dimatikan. Ketuk untuk menyalakan.";
        if (worker != null) worker.interrupt();
        if (server != null) server.destroy();
        super.onDestroy();
    }
}
