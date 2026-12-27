package x.ps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;

import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PairingService extends Service {
    public static final String PREFS_NAME = "PrimeSensiPoC";
    public static final String ACTION_START = "x.ps.action.START_PAIRING";
    public static final String ACTION_SUBMIT_CODE = "x.ps.action.SUBMIT_CODE";
    public static final String ACTION_STOP = "x.ps.action.STOP_PAIRING";

    private static final String CHANNEL_ID = "prime_sensi_pairing";
    private static final int NOTIF_ID = 1001;
    private static final String KEY_CODE = "pairing_code_input";
    private static final String SERVICE_PAIRING = "_adb-tls-pairing._tcp.";
    private static final String SERVICE_CONNECT = "_adb-tls-connect._tcp.";

    private SharedPreferences sp;
    private NotificationManager nm;
    private NsdManager nsdManager;
    private WifiManager.MulticastLock multicastLock;
    private ExecutorService executor;

    private NsdManager.DiscoveryListener pairingDiscovery;
    private NsdManager.DiscoveryListener connectDiscovery;
    private final Queue<NsdServiceInfo> resolveQueue = new ArrayDeque<>();
    private boolean resolving = false;
    private boolean destroyed = false;

    @Override
    public void onCreate() {
        super.onCreate();
        sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
        executor = Executors.newSingleThreadExecutor();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null && intent.getAction() != null)
                ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            updateStatus("Pencarian pairing dihentikan.", false);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_SUBMIT_CODE.equals(action)) {
            Notification busy = buildNotification("Memasangkan perangkat...", "Mengirim kode pairing ke adbd...", false);
            startForegroundCompat(busy);
            handleCodeSubmission(intent);
            return START_NOT_STICKY;
        }

        // ACTION_START
        sp.edit()
                .remove("pair_host")
                .remove("pair_port")
                .putString("status_text", "Mencari layanan pairing...")
                .putBoolean("service_running", true)
                .apply();

        startForegroundCompat(buildNotification(
                "Mencari layanan pairing",
                "Buka Proses debug nirkabel lalu ketuk Sambungkan dengan kode penyambungan.",
                false));

        acquireMulticastLock();
        startDiscovery();
        return START_NOT_STICKY;
    }

    private void handleCodeSubmission(Intent intent) {
        CharSequence raw = null;
        if (intent != null && RemoteInput.getResultsFromIntent(intent) != null) {
            raw = RemoteInput.getResultsFromIntent(intent).getCharSequence(KEY_CODE);
        }
        final String code = raw == null ? "" : raw.toString().replaceAll("\\s+", "");
        final String pairHost = sp.getString("pair_host", "");
        final int pairPort = sp.getInt("pair_port", 0);

        if (code.length() < 6 || pairHost.isEmpty() || pairPort <= 0) {
            String msg = "Kode harus 6 digit atau port pairing belum terdeteksi.";
            updateStatus(msg, true);
            nm.notify(NOTIF_ID, buildNotification("Gagal pairing", msg, true));
            return;
        }

        executor.execute(() -> {
            try {
                AdbManager adb = AdbManager.getInstance(getApplicationContext());
                boolean ok = adb.pair(pairHost, pairPort, code);
                if (ok) {
                    String connectHost = sp.getString("connect_host", "");
                    int connectPort = sp.getInt("connect_port", 0);
                    String doneMsg = "Pairing berhasil! Kembali ke Prime Sensi.";

                    if (!connectHost.isEmpty() && connectPort > 0) {
                        try {
                            boolean connected = adb.connect(connectHost, connectPort);
                            if (connected) {
                                doneMsg = "Pairing berhasil & terhubung ke " + connectHost + ":" + connectPort;
                            }
                        } catch (Throwable ignored) {}
                    }

                    sp.edit()
                            .putBoolean("is_paired", true)
                            .putString("status_text", doneMsg)
                            .apply();
                    nm.notify(NOTIF_ID, buildNotification("Pairing berhasil", doneMsg, false));
                } else {
                    String failMsg = "Kode ditolak. Buka popup kode baru lalu coba lagi.";
                    updateStatus(failMsg, true);
                    nm.notify(NOTIF_ID, buildNotification("Pairing gagal", failMsg, true));
                }
            } catch (Throwable t) {
                String err = "Pairing error: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                updateStatus(err, true);
                nm.notify(NOTIF_ID, buildNotification("Pairing gagal", err, true));
            }
        });
    }

    private void startDiscovery() {
        stopDiscovery();
        if (nsdManager == null) {
            updateStatus("NsdManager tidak tersedia di perangkat ini.", false);
            return;
        }

        pairingDiscovery = createDiscoveryListener(true);
        connectDiscovery = createDiscoveryListener(false);

        try {
            nsdManager.discoverServices(SERVICE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingDiscovery);
        } catch (Throwable t) {
            updateStatus("Gagal scan pairing: " + t.getMessage(), false);
        }
        try {
            nsdManager.discoverServices(SERVICE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectDiscovery);
        } catch (Throwable ignored) {}
    }

    private NsdManager.DiscoveryListener createDiscoveryListener(final boolean isPairing) {
        return new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String regType) {}

            @Override
            public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (destroyed) return;
                String type = serviceInfo.getServiceType();
                if (type != null && (type.contains("adb-tls-pairing") || type.contains("adb-tls-connect"))) {
                    enqueueResolve(serviceInfo);
                }
            }

            @Override
            public void onServiceLost(NsdServiceInfo serviceInfo) {
                if (isPairing && !sp.getBoolean("is_paired", false)) {
                    sp.edit().remove("pair_host").remove("pair_port").apply();
                }
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {}

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                if (isPairing) {
                    updateStatus("Scan pairing gagal (kode " + errorCode + ")", false);
                }
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
        };
    }

    private synchronized void enqueueResolve(NsdServiceInfo info) {
        resolveQueue.add(info);
        processNextResolve();
    }

    private synchronized void processNextResolve() {
        if (destroyed || resolving || resolveQueue.isEmpty() || nsdManager == null) return;
        final NsdServiceInfo next = resolveQueue.poll();
        if (next == null) return;
        resolving = true;

        try {
            nsdManager.resolveService(next, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    synchronized (PairingService.this) {
                        resolving = false;
                        processNextResolve();
                    }
                }

                @Override
                public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    InetAddress hostAddr = serviceInfo.getHost();
                    String host = hostAddr != null ? hostAddr.getHostAddress() : "";
                    int port = serviceInfo.getPort();
                    String type = serviceInfo.getServiceType() != null ? serviceInfo.getServiceType() : "";

                    if (!host.isEmpty() && port > 0) {
                        if (type.contains("adb-tls-pairing")) {
                            sp.edit()
                                    .putString("pair_host", host)
                                    .putInt("pair_port", port)
                                    .putString("status_text", "Layanan pairing ditemukan: " + host + ":" + port)
                                    .apply();
                            nm.notify(NOTIF_ID, buildNotification(
                                    "Layanan pairing ditemukan",
                                    host + ":" + port + " — ketuk Masukkan kode pairing",
                                    true));
                        } else if (type.contains("adb-tls-connect")) {
                            sp.edit()
                                    .putString("connect_host", host)
                                    .putInt("connect_port", port)
                                    .apply();
                        }
                    }

                    synchronized (PairingService.this) {
                        resolving = false;
                        processNextResolve();
                    }
                }
            });
        } catch (Throwable t) {
            resolving = false;
            processNextResolve();
        }
    }

    private Notification buildNotification(String title, String content, boolean withCodeInput) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(title)
                .setContentText(content)
                .setStyle(new Notification.BigTextStyle().bigText(content))
                .setContentIntent(contentPi)
                .setOngoing(true);

        if (withCodeInput) {
            RemoteInput remoteInput = new RemoteInput.Builder(KEY_CODE)
                    .setLabel("Kode pairing 6 digit")
                    .build();

            Intent replyIntent = new Intent(this, PairingService.class);
            replyIntent.setAction(ACTION_SUBMIT_CODE);
            int replyFlags = Build.VERSION.SDK_INT >= 31
                    ? (PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent replyPi = PendingIntent.getService(this, 1, replyIntent, replyFlags);

            Notification.Action replyAction = new Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_edit),
                    "Masukkan kode pairing",
                    replyPi)
                    .addRemoteInput(remoteInput)
                    .setAllowGeneratedReplies(false)
                    .build();
            nb.addAction(replyAction);
        }

        Intent stopIntent = new Intent(this, PairingService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 2, stopIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nb.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "Hentikan pencarian",
                stopPi).build());

        return nb.build();
    }

    private void startForegroundCompat(Notification notif) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Pairing Wireless Debugging", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Status dan input kode pairing ADB nirkabel Prime Sensi");
        if (nm != null) nm.createNotificationChannel(ch);
    }

    private void updateStatus(String msg, boolean keepRunning) {
        sp.edit()
                .putString("status_text", msg)
                .putBoolean("service_running", keepRunning)
                .apply();
    }

    private void acquireMulticastLock() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("prime_sensi_mdns");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable ignored) {}
    }

    private void stopDiscovery() {
        if (nsdManager == null) return;
        if (pairingDiscovery != null) {
            try { nsdManager.stopServiceDiscovery(pairingDiscovery); } catch (Throwable ignored) {}
            pairingDiscovery = null;
        }
        if (connectDiscovery != null) {
            try { nsdManager.stopServiceDiscovery(connectDiscovery); } catch (Throwable ignored) {}
            connectDiscovery = null;
        }
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        stopDiscovery();
        if (multicastLock != null && multicastLock.isHeld()) {
            try { multicastLock.release(); } catch (Throwable ignored) {}
        }
        sp.edit().putBoolean("service_running", false).apply();
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
