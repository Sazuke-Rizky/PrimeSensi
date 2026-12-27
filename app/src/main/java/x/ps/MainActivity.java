package x.ps;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_NOTIF = 200;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private SharedPreferences sp;
    private float dp;

    private TextView tvStatus;
    private TextView tvPorts;
    private TextView tvConnState;
    private EditText etHostPort;
    private EditText etCmd;
    private TextView tvLog;

    private final int colBg = Color.parseColor("#0E0F12");
    private final int colCard = Color.parseColor("#17181C");
    private final int colSurface = Color.parseColor("#1E2026");
    private final int colBorder = Color.parseColor("#272930");
    private final int colAccent = Color.parseColor("#7C3AED");
    private final int colMuted = Color.parseColor("#8F94A0");
    private final int colSoft = Color.parseColor("#D4D7DD");

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences(PairingService.PREFS_NAME, MODE_PRIVATE);

        Window win = getWindow();
        if (win != null) {
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            win.setStatusBarColor(colBg);
            win.setNavigationBarColor(colBg);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(colBg);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(18), px(24), px(18), px(32));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Prime Sensi — ADB PoC");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(22f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText("Tes pairing mandiri (Wireless Debugging) & command shell");
        tvSub.setTextColor(colMuted);
        tvSub.setTextSize(13f);
        LinearLayout.LayoutParams subLp = lpMatchWrap();
        subLp.topMargin = px(4);
        subLp.bottomMargin = px(18);
        root.addView(tvSub, subLp);

        // ===== KARTU STATUS =====
        LinearLayout statusCard = makeCard();
        tvConnState = makeLabel("Koneksi: Belum terhubung", Color.WHITE, 15f, true);
        statusCard.addView(tvConnState);

        tvStatus = makeLabel("Status: Menunggu pairing", colSoft, 12.5f, false);
        LinearLayout.LayoutParams stLp = lpMatchWrap();
        stLp.topMargin = px(6);
        statusCard.addView(tvStatus, stLp);

        tvPorts = makeLabel("Pairing: -   |   Connect: -", colMuted, 11.5f, false);
        tvPorts.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams ptLp = lpMatchWrap();
        ptLp.topMargin = px(6);
        statusCard.addView(tvPorts, ptLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = lpMatchWrap();
        brLp.topMargin = px(14);
        statusCard.addView(btnRow, brLp);

        Button btnPair = makeButton("1. Mulai Pairing", colAccent, Color.WHITE);
        LinearLayout.LayoutParams bpLp = new LinearLayout.LayoutParams(0, px(46), 1f);
        bpLp.rightMargin = px(6);
        btnPair.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startPairingFlow();
            }
        });
        btnRow.addView(btnPair, bpLp);

        Button btnStop = makeButton("Stop Service", colSurface, colSoft);
        btnStop.setBackground(roundRect(colSurface, 12f, colBorder));
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(px(116), px(46));
        bsLp.leftMargin = px(6);
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent stop = new Intent(MainActivity.this, PairingService.class);
                stop.setAction(PairingService.ACTION_STOP);
                startService(stop);
                appendLog("Menghentikan PairingService...");
            }
        });
        btnRow.addView(btnStop, bsLp);
        root.addView(statusCard, cardLp());

        // ===== KARTU CONNECT =====
        LinearLayout connCard = makeCard();
        connCard.addView(makeLabel("2. Sambungkan (Connect Port)", Color.WHITE, 14.5f, true));

        TextView tvConnHint = makeLabel(
                "Otomatis terisi saat Wireless Debugging menyala. Untuk Mode TCP/IP isi 127.0.0.1:5555.",
                colMuted, 11.5f, false);
        LinearLayout.LayoutParams chLp = lpMatchWrap();
        chLp.topMargin = px(4);
        chLp.bottomMargin = px(10);
        connCard.addView(tvConnHint, chLp);

        etHostPort = makeInput("Contoh: 192.168.1.10:38073");
        etHostPort.setTypeface(Typeface.MONOSPACE);
        connCard.addView(etHostPort, lpMatchWrap());

        Button btnConnect = makeButton("Connect ke ADB", colAccent, Color.WHITE);
        LinearLayout.LayoutParams bcLp = lpMatchHeight(46);
        bcLp.topMargin = px(10);
        btnConnect.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                connectAdb();
            }
        });
        connCard.addView(btnConnect, bcLp);
        root.addView(connCard, cardLp());

        // ===== KARTU TES SHELL =====
        LinearLayout shellCard = makeCard();
        shellCard.addView(makeLabel("3. Tes Command Shell", Color.WHITE, 14.5f, true));

        etCmd = makeInput("Perintah shell");
        etCmd.setTypeface(Typeface.MONOSPACE);
        etCmd.setText("id && getprop ro.product.model");
        LinearLayout.LayoutParams cmdLp = lpMatchWrap();
        cmdLp.topMargin = px(10);
        shellCard.addView(etCmd, cmdLp);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams crLp = lpMatchWrap();
        crLp.topMargin = px(8);
        shellCard.addView(chipRow, crLp);

        chipRow.addView(makeChip("echo ok"));
        chipRow.addView(makeChip("id"));
        chipRow.addView(makeChip("wm size"));

        Button btnRun = makeButton("Jalankan Shell", colAccent, Color.WHITE);
        LinearLayout.LayoutParams rLp = lpMatchHeight(46);
        rLp.topMargin = px(12);
        btnRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runShellCommand();
            }
        });
        shellCard.addView(btnRun, rLp);

        tvLog = new TextView(this);
        tvLog.setText("Log output muncul di sini...");
        tvLog.setTextColor(colSoft);
        tvLog.setTextSize(12f);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextIsSelectable(true);
        tvLog.setPadding(px(12), px(12), px(12), px(12));
        tvLog.setBackground(roundRect(Color.parseColor("#0B0C0F"), 12f, colBorder));
        LinearLayout.LayoutParams logLp = lpMatchWrap();
        logLp.topMargin = px(12);
        shellCard.addView(tvLog, logLp);

        root.addView(shellCard, cardLp());
        setContentView(scroll);
    }

    private void startPairingFlow() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF);
            return;
        }
        launchServiceAndDevSettings();
    }

    private void launchServiceAndDevSettings() {
        Intent svc = new Intent(this, PairingService.class);
        svc.setAction(PairingService.ACTION_START);
        startForegroundService(svc);
        appendLog("PairingService dimulai. Buka Proses debug nirkabel...");

        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "Buka Pengaturan → Opsi Pengembang secara manual.", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {}
        }
    }

    private void connectAdb() {
        String raw = etHostPort.getText().toString().trim();
        if (raw.isEmpty() || !raw.contains(":")) {
            Toast.makeText(this, "Isi IP:Port yang valid (contoh 192.168.1.10:38073)", Toast.LENGTH_SHORT).show();
            return;
        }
        int sep = raw.lastIndexOf(':');
        final String host = raw.substring(0, sep).trim();
        final int port;
        try {
            port = Integer.parseInt(raw.substring(sep + 1).trim());
        } catch (NumberFormatException e) {
            Toast.makeText(this, "Port tidak valid", Toast.LENGTH_SHORT).show();
            return;
        }

        appendLog("Menghubungkan ke " + host + ":" + port + " ...");
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    AdbManager adb = AdbManager.getInstance(getApplicationContext());
                    final boolean ok = adb.connect(host, port);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            appendLog(ok ? "TERHUBUNG ke " + host + ":" + port : "Gagal connect (coba pairing ulang)");
                            refreshStatus();
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("Error connect: " + t.getMessage());
                            refreshStatus();
                        }
                    });
                }
            }
        });
    }

    private void runShellCommand() {
        final String cmd = etCmd.getText().toString().trim();
        if (cmd.isEmpty()) return;
        appendLog("$ " + cmd);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    AdbManager adb = AdbManager.getInstance(getApplicationContext());
                    final String out = adb.runShell(cmd);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            appendLog(out.trim().isEmpty() ? "(selesai tanpa output)" : out.trim());
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            appendLog("Error shell: " + t.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void refreshStatus() {
        String st = sp.getString("status_text", "Menunggu pairing");
        String pHost = sp.getString("pair_host", "");
        int pPort = sp.getInt("pair_port", 0);
        String cHost = sp.getString("connect_host", "");
        int cPort = sp.getInt("connect_port", 0);

        tvStatus.setText("Status: " + st);
        String pairLabel = (!pHost.isEmpty() && pPort > 0) ? (pHost + ":" + pPort) : "-";
        String connLabel = (!cHost.isEmpty() && cPort > 0) ? (cHost + ":" + cPort) : "-";
        tvPorts.setText("Pairing: " + pairLabel + "\nConnect: " + connLabel);

        if (etHostPort.getText().toString().trim().isEmpty() && !cHost.isEmpty() && cPort > 0) {
            etHostPort.setText(cHost + ":" + cPort);
        }

        boolean connected = false;
        try {
            connected = AdbManager.getInstance(getApplicationContext()).isConnected();
        } catch (Throwable ignored) {}
        tvConnState.setText(connected ? "Koneksi: Terhubung (shell siap)" : "Koneksi: Belum terhubung");
        tvConnState.setTextColor(connected ? colAccent : Color.WHITE);
    }

    private void appendLog(String line) {
        String cur = tvLog.getText().toString();
        if ("Log output muncul di sini...".equals(cur)) cur = "";
        String next = cur.isEmpty() ? line : (cur + "\n" + line);
        tvLog.setText(next);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchServiceAndDevSettings();
            } else {
                Toast.makeText(this, "Izin notifikasi wajib agar kolom kode pairing muncul.", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(refresher);
        executor.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(16), px(16), px(16), px(16));
        card.setBackground(roundRect(colCard, 16f, colBorder));
        return card;
    }

    private TextView makeLabel(String text, int color, float spSize, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(spSize);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private EditText makeInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(colMuted);
        et.setTextColor(Color.WHITE);
        et.setTextSize(13.5f);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        et.setPadding(px(12), px(12), px(12), px(12));
        et.setBackground(roundRect(colSurface, 12f, colBorder));
        return et;
    }

    private Button makeButton(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(14f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(0);
        b.setBackground(roundRect(bg, 12f, 0));
        b.setBackgroundTintList(null);
        b.setElevation(0f);
        return b;
    }

    private View makeChip(final String cmdText) {
        TextView chip = new TextView(this);
        chip.setText(cmdText);
        chip.setTextColor(colSoft);
        chip.setTextSize(11.5f);
        chip.setTypeface(Typeface.MONOSPACE);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(px(10), px(6), px(10), px(6));
        chip.setBackground(roundRect(colSurface, 8f, colBorder));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                etCmd.setText(cmdText);
            }
        });
        return chip;
    }

    private GradientDrawable roundRect(int fill, float radiusDp, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusDp * dp);
        if (stroke != 0) d.setStroke(px(1), stroke);
        return d;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = lpMatchWrap();
        lp.bottomMargin = px(14);
        return lp;
    }

    private LinearLayout.LayoutParams lpMatchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams lpMatchHeight(int dpHeight) {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(dpHeight));
    }

    private int px(int valueDp) {
        return Math.round(valueDp * dp);
    }
}
