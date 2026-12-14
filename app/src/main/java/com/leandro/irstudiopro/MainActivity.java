package com.leandro.irstudiopro;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.ConsumerIrManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * IR Studio Pro 2.2 - controle remoto personalizavel.
 *
 * - Botoes livres (arrastar no modo edicao), emoji/nome/tamanho/cor por tecla.
 * - Aprende codigos com o dongle USB-C Tiqiaa Tview (VID 0x10C4/PID 0x8468),
 *   protocolo documentado por XenRE (Habr 2020) e pelo driver tiqiaa_lirc:
 *   pacotes "ST" cmdId cmd "EN" fragmentados; V=versao, S=envio, R=recepcao,
 *   C=cancela, O=pede captura, D=dados IR (ticks de 16 us, bit alto=pulso).
 * - Emite pelo emissor infravermelho do celular (ConsumerIrManager).
 * - Varios controles, persistencia local em JSON (SharedPreferences),
 *   exportar/importar por texto.
 */
public class MainActivity extends Activity {

    private static final String ACTION_USB_PERMISSION =
            "com.leandro.irstudiopro.USB_PERMISSION";
    private static final String PREFS = "ir_studio_pro";
    private static final String KEY_DATA = "data_v2";
    private static final int DEFAULT_FREQ = 38000;

    // Codigo real do botao "Voltar" da TV do Leandro, capturado com a pecinha
    // em 2026-12-14 (quadro unico; a captura tinha o quadro repetido 2x).
    private static final int[] VOLTAR_TV_PATTERN = {
            4032, 3936, 512, 1936, 528, 1936, 512, 1936, 528, 1936, 528, 960,
            512, 960, 528, 1936, 528, 960, 528, 960, 528, 1936, 528, 1936,
            528, 1920, 528, 960, 528, 960, 528, 960, 528, 1920, 528, 1920,
            528, 960, 528, 1936, 528, 1920, 528, 960, 528, 960, 528, 960, 528
    };

    private static final String[] EMOJIS = {
            "⏻", "🔊", "🔉", "🔇", "⬆️", "⬇️", "⬅️", "➡️", "⭕", "↩️",
            "🏠", "📺", "▶️", "⏸️", "⏭️", "⏮️", "⏩", "⏪", "🔢", "➕",
            "➖", "❄️", "🔥", "🌡️", "🌀", "💡", "🎵", "🎬", "📡", "⚙️",
            "🔆", "🔅", "🎮", "⭐", "❤️", "1️⃣", "2️⃣", "3️⃣", "0️⃣", "🔴"
    };
    private static final int[] COLORS = {
            0xFF1565C0, 0xFF2E7D32, 0xFFC62828, 0xFF6A1B9A, 0xFFEF6C00,
            0xFF00838F, 0xFFAD1457, 0xFF4527A0, 0xFF37474F, 0xFF827717
    };
    private static final String[] COLOR_NAMES = {
            "Azul", "Verde", "Vermelho", "Roxo", "Laranja",
            "Ciano", "Rosa", "Indigo", "Cinza", "Oliva"
    };

    // ---------- Modelo ----------
    static class Btn {
        String id = UUID.randomUUID().toString();
        String name = "Tecla";
        String emoji = "⭐";
        double x = 0.5, y = 0.5;      // centro, fracao da tela do controle
        int size = 1;                  // 0=P 1=M 2=G
        int color = COLORS[0];
        int freq = DEFAULT_FREQ;
        int[] pattern = null;          // tempos em us, pulso/pausa alternados

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("name", name); o.put("emoji", emoji);
            o.put("x", x); o.put("y", y); o.put("size", size);
            o.put("color", color); o.put("freq", freq);
            if (pattern != null) {
                JSONArray a = new JSONArray();
                for (int v : pattern) a.put(v);
                o.put("pattern", a);
            }
            return o;
        }
        static Btn fromJson(JSONObject o) {
            Btn b = new Btn();
            b.id = o.optString("id", b.id);
            b.name = o.optString("name", "Tecla");
            b.emoji = o.optString("emoji", "⭐");
            b.x = clamp01(o.optDouble("x", 0.5));
            b.y = clamp01(o.optDouble("y", 0.5));
            b.size = Math.max(0, Math.min(2, o.optInt("size", 1)));
            b.color = o.optInt("color", COLORS[0]);
            b.freq = o.optInt("freq", DEFAULT_FREQ);
            JSONArray a = o.optJSONArray("pattern");
            if (a != null && a.length() > 0) {
                b.pattern = new int[a.length()];
                for (int i = 0; i < a.length(); i++) b.pattern[i] = a.optInt(i, 0);
            }
            return b;
        }
    }

    static class Remote {
        String id = UUID.randomUUID().toString();
        String name = "Controle";
        List<Btn> buttons = new ArrayList<>();
        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("name", name);
            JSONArray a = new JSONArray();
            for (Btn b : buttons) a.put(b.toJson());
            o.put("buttons", a);
            return o;
        }
        static Remote fromJson(JSONObject o) {
            Remote r = new Remote();
            r.id = o.optString("id", r.id);
            r.name = o.optString("name", "Controle");
            JSONArray a = o.optJSONArray("buttons");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject bo = a.optJSONObject(i);
                if (bo != null) r.buttons.add(Btn.fromJson(bo));
            }
            return r;
        }
    }

    private static double clamp01(double v) {
        return Math.max(0.04, Math.min(0.96, v));
    }

    private final List<Remote> remotes = new ArrayList<>();
    private String selectedRemoteId = null;
    private boolean editMode = false;

    // ---------- UI ----------
    private FrameLayout canvas;
    private Button remoteNameBtn;
    private Button editToggleBtn;
    private LinearLayout editBar;
    private TextView hintView;

    // ---------- USB / Tiqiaa ----------
    private UsbManager usbManager;
    private UsbDevice currentDevice;
    private UsbDeviceConnection connection;
    private Thread readThread;
    private volatile boolean reading = false;
    private UsbEndpoint epIn;
    private UsbEndpoint epOut;
    private UsbInterface claimedInterface;
    private boolean isTiqiaa = false;
    private String openedDeviceName = null;
    private volatile boolean handshakeDone = false;
    private volatile boolean handshakeInProgress = false;
    private volatile long handshakeStartedAt = 0;
    private volatile int handshakeGeneration = 0;
    private volatile long lastRxAt = 0;
    private volatile int rxCount = 0;
    private volatile int lastDeviceState = -1;
    private int cmdIdCounter = 0;
    private int packCounter = 0;
    // Serializa sequencias inteiras de comandos (handshake, preparacao,
    // reset) para nao se misturarem entre capturas.
    private final Object dongleSeqLock = new Object();
    private final ByteArrayOutputStream assembly = new ByteArrayOutputStream();
    private int assemblyPackIdx = -1;
    private int assemblyFragCount = 0;
    private int assemblyNextFrag = 0;

    // ---------- Aprendizado ----------
    private Btn learningTarget = null;
    private int[] pendingPattern = null;
    private TextView learnStatusView = null;
    private Button learnTestBtn = null;
    private Button learnSaveBtn = null;
    private Button learnRetryBtn = null;
    private Button learnCancelBtn = null;
    // Janela longa de captura: tempo de sobra para mirar e apertar
    // varias vezes, com rearmes periodicos (C -> O) sem reset completo.
    private static final long LEARN_WINDOW_MS = 25000;
    private static final long LEARN_REARM_MS = 2800;
    private volatile boolean learnArmed = false;
    private volatile long learnDeadline = 0;
    private volatile long learnArmedAt = 0;
    // Geracao do aprendizado: cada tentativa nova invalida vigias e
    // respostas atrasadas da tentativa anterior.
    private volatile int learnGeneration = 0;
    private volatile boolean learnRequested = false;
    private volatile int recoveryGeneration = -1;
    private int shortCaptureCount = 0;

    // ---------- Log / diagnostico ----------
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat timeFmt =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private TextView diagLogView = null;
    private ScrollView diagScroll = null;
    private TextView diagStatusView = null;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            try {
                String action = intent.getAction();
                if (ACTION_USB_PERMISSION.equals(action)) {
                    UsbDevice device = getDeviceFromIntent(intent);
                    boolean granted = intent.getBooleanExtra(
                            UsbManager.EXTRA_PERMISSION_GRANTED, false);
                    if (granted && device != null) {
                        log("Permissao USB concedida para: " + device.getDeviceName());
                        openAndRead(device);
                    } else {
                        learnGeneration++;
                        learnRequested = false;
                        learnArmed = false;
                        refreshLearnButtons();
                        setLearnStatus("Permissao USB negada. Toque em \"Tentar de novo\" e autorize na janela.");
                        log("Permissao USB NEGADA pelo usuario/sistema.");
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    UsbDevice device = getDeviceFromIntent(intent);
                    log("Dispositivo USB conectado: "
                            + (device != null ? device.getDeviceName() : "?"));
                    scanDevices(learningTarget != null);
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    UsbDevice device = getDeviceFromIntent(intent);
                    String name = device != null ? device.getDeviceName() : null;
                    log("Dispositivo USB desconectado: " + (name != null ? name : "?"));
                    if (name == null || name.equals(openedDeviceName)
                            || (currentDevice != null
                            && name.equals(currentDevice.getDeviceName()))) {
                        learnGeneration++;
                        learnRequested = false;
                        learnArmed = false;
                        refreshLearnButtons();
                        stopReading();
                        currentDevice = null;
                        if (learningTarget != null) {
                            setLearnStatus("Pecinha desconectada. Plugue a pecinha USB-C de novo "
                                    + "e toque em Tentar de novo.");
                        }
                    }
                }
            } catch (Exception e) {
                try { log("Aviso no evento USB: " + e.getClass().getSimpleName()); }
                catch (Exception ignored) {}
            }
        }
    };

    private UsbDevice getDeviceFromIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        } else {
            @SuppressWarnings("deprecation")
            UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            return d;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        } catch (Exception e) {
            usbManager = null;
        }
        loadData();
        buildUi();
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(ACTION_USB_PERMISSION);
            filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
            filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(usbReceiver, filter);
            }
        } catch (Exception e) {
            log("Aviso: nao foi possivel registrar o ouvinte USB ("
                    + e.getClass().getSimpleName() + ").");
        }
        log("IR Studio Pro 2.2 iniciado. " + emitterInfoText());
        try { scanDevices(false); } catch (Exception e) {
            log("Aviso ao procurar USB na abertura: " + e.getClass().getSimpleName());
        }
        renderRemote();
    }

    @Override
    protected void onDestroy() {
        stopReading();
        try { unregisterReceiver(usbReceiver); } catch (Exception ignored) {}
        super.onDestroy();
    }

    // ---------- Persistencia ----------

    private void loadData() {
        remotes.clear();
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            String raw = prefs.getString(KEY_DATA, null);
            if (raw != null) {
                JSONObject root = new JSONObject(raw);
                selectedRemoteId = root.optString("selected", null);
                JSONArray arr = root.optJSONArray("remotes");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    JSONObject ro = arr.optJSONObject(i);
                    if (ro != null) remotes.add(Remote.fromJson(ro));
                }
            }
        } catch (Exception e) {
            remotes.clear();
        }
        if (remotes.isEmpty()) {
            remotes.add(exampleRemote());
            selectedRemoteId = remotes.get(0).id;
            saveData();
        }
        if (currentRemote() == null) selectedRemoteId = remotes.get(0).id;
    }

    private Remote exampleRemote() {
        Remote r = new Remote();
        r.name = "Minha TV";
        r.buttons.add(makeBtn("Ligar", "⏻", 0.20, 0.10, 1, COLORS[2], null));
        r.buttons.add(makeBtn("Home", "🏠", 0.50, 0.10, 1, COLORS[3], null));
        r.buttons.add(makeBtn("Voltar", "↩️", 0.80, 0.10, 1, COLORS[0],
                VOLTAR_TV_PATTERN.clone()));
        r.buttons.add(makeBtn("Cima", "⬆️", 0.50, 0.30, 1, COLORS[0], null));
        r.buttons.add(makeBtn("Esquerda", "⬅️", 0.20, 0.45, 1, COLORS[0], null));
        r.buttons.add(makeBtn("OK", "⭕", 0.50, 0.45, 2, COLORS[1], null));
        r.buttons.add(makeBtn("Direita", "➡️", 0.80, 0.45, 1, COLORS[0], null));
        r.buttons.add(makeBtn("Baixo", "⬇️", 0.50, 0.62, 1, COLORS[0], null));
        r.buttons.add(makeBtn("Vol +", "🔊", 0.20, 0.82, 1, COLORS[5], null));
        r.buttons.add(makeBtn("Mudo", "🔇", 0.50, 0.82, 1, COLORS[8], null));
        r.buttons.add(makeBtn("Vol -", "🔉", 0.80, 0.82, 1, COLORS[5], null));
        return r;
    }

    private Btn makeBtn(String name, String emoji, double x, double y,
                        int size, int color, int[] pattern) {
        Btn b = new Btn();
        b.name = name; b.emoji = emoji; b.x = x; b.y = y;
        b.size = size; b.color = color; b.pattern = pattern;
        return b;
    }

    private void saveData() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 2);
            root.put("selected", selectedRemoteId);
            JSONArray arr = new JSONArray();
            for (Remote r : remotes) arr.put(r.toJson());
            root.put("remotes", arr);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_DATA, root.toString()).apply();
        } catch (Exception e) {
            log("Aviso: nao foi possivel salvar (" + e.getClass().getSimpleName() + ").");
        }
    }

    private String exportJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("app", "IR Studio Pro");
            root.put("version", 2);
            JSONArray arr = new JSONArray();
            for (Remote r : remotes) arr.put(r.toJson());
            root.put("remotes", arr);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private Remote currentRemote() {
        for (Remote r : remotes) if (r.id.equals(selectedRemoteId)) return r;
        return remotes.isEmpty() ? null : remotes.get(0);
    }

    // ---------- Interface principal ----------

    private void buildUi() {
        int pad = dp(12);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#101418"));
        root.setPadding(pad, pad, pad, pad);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(pad + insets.getSystemWindowInsetLeft(),
                    pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(),
                    pad + insets.getSystemWindowInsetBottom());
            return insets;
        });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        remoteNameBtn = makeButton("Controle ▾");
        remoteNameBtn.setTextSize(19);
        remoteNameBtn.setTypeface(Typeface.DEFAULT_BOLD);
        remoteNameBtn.setOnClickListener(v -> showRemoteSelector());
        header.addView(remoteNameBtn, weightParams());

        editToggleBtn = makeButton("✏️ Editar");
        editToggleBtn.setOnClickListener(v -> setEditMode(!editMode));
        header.addView(editToggleBtn, wrapParams());

        Button menuBtn = makeButton("☰");
        menuBtn.setOnClickListener(v -> showMainMenu());
        header.addView(menuBtn, wrapParams());
        root.addView(header);

        editBar = new LinearLayout(this);
        editBar.setOrientation(LinearLayout.HORIZONTAL);
        editBar.setGravity(Gravity.CENTER_VERTICAL);
        Button addBtn = makeButton("➕ Novo botão");
        addBtn.setOnClickListener(v -> addNewButton());
        editBar.addView(addBtn, wrapParams());
        TextView editHint = new TextView(this);
        editHint.setText("Arraste para mover • Toque para editar");
        editHint.setTextColor(Color.parseColor("#FFE082"));
        editHint.setTextSize(14);
        editHint.setPadding(dp(8), 0, 0, 0);
        editBar.addView(editHint, weightParams());
        editBar.setVisibility(View.GONE);
        root.addView(editBar);

        canvas = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#171E27"));
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), Color.parseColor("#2A3646"));
        canvas.setBackground(bg);
        LinearLayout.LayoutParams canvasParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        canvasParams.setMargins(0, dp(8), 0, dp(8));
        root.addView(canvas, canvasParams);
        canvas.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if ((r - l) != (orr - ol) || (b - t) != (ob - ot)) positionButtons();
        });

        hintView = new TextView(this);
        hintView.setTextColor(Color.parseColor("#9FB3C8"));
        hintView.setTextSize(14);
        hintView.setGravity(Gravity.CENTER);
        root.addView(hintView);

        setContentView(root);
        updateHeader();
    }

    private void updateHeader() {
        Remote r = currentRemote();
        if (remoteNameBtn != null) {
            remoteNameBtn.setText((r == null ? "Controle" : r.name) + "  ▾");
        }
        if (editToggleBtn != null) {
            editToggleBtn.setText(editMode ? "✅ Pronto" : "✏️ Editar");
        }
        if (editBar != null) editBar.setVisibility(editMode ? View.VISIBLE : View.GONE);
        if (hintView != null) {
            hintView.setText(editMode
                    ? "Modo edição: arraste os botões, toque num botão para mudar nome, emoji, cor e aprender o código."
                    : "Aponte o celular para o aparelho e toque numa tecla. Botões apagados ainda não têm código aprendido.");
        }
    }

    private void setEditMode(boolean on) {
        editMode = on;
        updateHeader();
        renderRemote();
    }

    private int btnSizeDp(Btn b) {
        return b.size == 0 ? 66 : (b.size == 2 ? 112 : 88);
    }

    private void renderRemote() {
        if (canvas == null) return;
        canvas.removeAllViews();
        Remote r = currentRemote();
        updateHeader();
        if (r == null || r.buttons.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Nenhum botão aqui ainda.\nToque em ✏️ Editar e depois em ➕ Novo botão.");
            empty.setTextColor(Color.parseColor("#9FB3C8"));
            empty.setTextSize(17);
            empty.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            empty.setLayoutParams(p);
            empty.setGravity(Gravity.CENTER);
            canvas.addView(empty);
            return;
        }
        for (Btn b : r.buttons) {
            Button view = new Button(this);
            view.setTag(b);
            view.setAllCaps(false);
            view.setText(b.emoji + "\n" + b.name);
            view.setTextSize(b.size == 0 ? 15 : (b.size == 2 ? 20 : 17));
            view.setTextColor(Color.WHITE);
            view.setTypeface(Typeface.DEFAULT_BOLD);
            view.setGravity(Gravity.CENTER);
            view.setPadding(dp(4), dp(4), dp(4), dp(4));
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(b.color);
            shape.setStroke(dp(editMode ? 3 : 1),
                    editMode ? Color.parseColor("#FFE082") : Color.parseColor("#00000055"));
            view.setBackground(shape);
            view.setElevation(dp(4));
            if (!editMode && b.pattern == null) view.setAlpha(0.45f);
            int s = dp(btnSizeDp(b));
            view.setLayoutParams(new FrameLayout.LayoutParams(s, (int) (s * 0.94f)));
            attachTouch(view, b);
            canvas.addView(view);
        }
        canvas.post(this::positionButtons);
    }

    private void positionButtons() {
        if (canvas == null) return;
        int w = canvas.getWidth();
        int h = canvas.getHeight();
        if (w == 0 || h == 0) return;
        for (int i = 0; i < canvas.getChildCount(); i++) {
            View v = canvas.getChildAt(i);
            Object tag = v.getTag();
            if (!(tag instanceof Btn)) continue;
            Btn b = (Btn) tag;
            int bw = v.getLayoutParams().width;
            int bh = v.getLayoutParams().height;
            float x = (float) (b.x * w - bw / 2.0);
            float y = (float) (b.y * h - bh / 2.0);
            x = Math.max(0, Math.min(w - bw, x));
            y = Math.max(0, Math.min(h - bh, y));
            v.setX(x);
            v.setY(y);
        }
    }

    private void attachTouch(Button view, Btn b) {
        final float[] downRaw = new float[2];
        final float[] startXY = new float[2];
        final boolean[] moved = new boolean[1];
        view.setOnTouchListener((v, event) -> {
            try {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRaw[0] = event.getRawX();
                        downRaw[1] = event.getRawY();
                        startXY[0] = v.getX();
                        startXY[1] = v.getY();
                        moved[0] = false;
                        v.bringToFront();
                        v.setScaleX(0.94f);
                        v.setScaleY(0.94f);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (editMode) {
                            float dx = event.getRawX() - downRaw[0];
                            float dy = event.getRawY() - downRaw[1];
                            if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                                moved[0] = true;
                            }
                            if (moved[0]) {
                                float nx = startXY[0] + dx;
                                float ny = startXY[1] + dy;
                                nx = Math.max(0, Math.min(canvas.getWidth() - v.getWidth(), nx));
                                ny = Math.max(0, Math.min(canvas.getHeight() - v.getHeight(), ny));
                                v.setX(nx);
                                v.setY(ny);
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                        if (editMode && moved[0]) {
                            b.x = clamp01((v.getX() + v.getWidth() / 2.0) / canvas.getWidth());
                            b.y = clamp01((v.getY() + v.getHeight() / 2.0) / canvas.getHeight());
                            saveData();
                        } else if (editMode) {
                            showButtonEditor(b);
                        } else {
                            onUseButton(b, v);
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                        return true;
                    default:
                        return false;
                }
            } catch (Exception e) {
                log("Aviso no toque: " + e.getClass().getSimpleName());
                return true;
            }
        });
    }

    private void onUseButton(Btn b, View v) {
        if (b.pattern == null || b.pattern.length == 0) {
            toast("O botão \"" + b.name + "\" ainda não tem código. "
                    + "Toque em ✏️ Editar, depois nele, e aprenda com a pecinha.");
            return;
        }
        if (transmitPattern(b.pattern, b.freq)) {
            vibrateShort();
            v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                            .setDuration(120).start()).start();
        }
    }

    private void addNewButton() {
        Remote r = currentRemote();
        if (r == null) return;
        Btn b = makeBtn("Nova tecla", "⭐", 0.5, 0.5, 1,
                COLORS[r.buttons.size() % COLORS.length], null);
        r.buttons.add(b);
        saveData();
        renderRemote();
        showButtonEditor(b);
    }

    // ---------- Editor de botao ----------

    private void showButtonEditor(Btn b) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(10));
        scroll.addView(box);

        box.addView(label("Nome da tecla"));
        EditText nameEdit = new EditText(this);
        nameEdit.setText(b.name);
        nameEdit.setSingleLine(true);
        box.addView(nameEdit);

        box.addView(label("Emoji da tecla"));
        EditText emojiEdit = new EditText(this);
        emojiEdit.setText(b.emoji);
        emojiEdit.setSingleLine(true);
        box.addView(emojiEdit);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(8);
        for (String e : EMOJIS) {
            Button eb = new Button(this);
            eb.setText(e);
            eb.setTextSize(19);
            eb.setAllCaps(false);
            eb.setPadding(dp(2), dp(2), dp(2), dp(2));
            eb.setOnClickListener(v -> emojiEdit.setText(e));
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams();
            gp.width = dp(44);
            gp.height = dp(48);
            grid.addView(eb, gp);
        }
        box.addView(grid);

        box.addView(label("Tamanho"));
        final int[] chosenSize = {b.size};
        LinearLayout sizeRow = new LinearLayout(this);
        String[] sizeNames = {"Pequeno", "Médio", "Grande"};
        Button[] sizeBtns = new Button[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            sizeBtns[i] = makeButton(sizeNames[i]);
            sizeBtns[i].setOnClickListener(v -> {
                chosenSize[0] = idx;
                for (int j = 0; j < 3; j++) {
                    sizeBtns[j].setAlpha(j == idx ? 1f : 0.45f);
                }
            });
            sizeBtns[i].setAlpha(i == b.size ? 1f : 0.45f);
            sizeRow.addView(sizeBtns[i], weightParams());
        }
        box.addView(sizeRow);

        box.addView(label("Cor"));
        final int[] chosenColor = {b.color};
        TextView colorName = new TextView(this);
        colorName.setTextColor(Color.WHITE);
        box.addView(colorName);
        LinearLayout colorRow = new LinearLayout(this);
        for (int i = 0; i < COLORS.length; i++) {
            final int idx = i;
            Button cb = new Button(this);
            cb.setText("");
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(COLORS[i]);
            shape.setStroke(dp(2), Color.WHITE);
            cb.setBackground(shape);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(36), dp(36));
            cp.setMargins(dp(3), dp(4), dp(3), dp(4));
            cb.setLayoutParams(cp);
            cb.setOnClickListener(v -> {
                chosenColor[0] = COLORS[idx];
                colorName.setText("Cor escolhida: " + COLOR_NAMES[idx]);
            });
            colorRow.addView(cb);
            if (COLORS[i] == b.color) colorName.setText("Cor escolhida: " + COLOR_NAMES[i]);
        }
        ScrollView colorScroll = new ScrollView(this);
        colorScroll.addView(colorRow);
        box.addView(colorScroll);

        TextView codeStatus = new TextView(this);
        codeStatus.setTextColor(Color.parseColor("#C8E6C9"));
        codeStatus.setTextSize(15);
        codeStatus.setPadding(0, dp(12), 0, dp(4));
        codeStatus.setText(b.pattern == null
                ? "Código infravermelho: ainda não aprendido."
                : "Código infravermelho: aprendido (" + b.pattern.length + " tempos).");
        box.addView(codeStatus);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Editar botão")
                .setView(scroll)
                .setPositiveButton("Salvar", (d, w) -> {
                    String name = nameEdit.getText().toString().trim();
                    String emoji = emojiEdit.getText().toString().trim();
                    b.name = name.isEmpty() ? "Tecla" : name;
                    b.emoji = emoji.isEmpty() ? "⭐" : emoji;
                    b.size = chosenSize[0];
                    b.color = chosenColor[0];
                    saveData();
                    renderRemote();
                })
                .setNegativeButton("Cancelar", null)
                .create();

        Button learnBtn = makeButton("🔴 Aprender código com a pecinha");
        learnBtn.setOnClickListener(v -> {
            // Salva nome/emoji/tamanho/cor antes de aprender.
            String name = nameEdit.getText().toString().trim();
            String emoji = emojiEdit.getText().toString().trim();
            b.name = name.isEmpty() ? "Tecla" : name;
            b.emoji = emoji.isEmpty() ? "⭐" : emoji;
            b.size = chosenSize[0];
            b.color = chosenColor[0];
            saveData();
            dialog.dismiss();
            showLearnDialog(b);
        });
        box.addView(learnBtn);

        Button testBtn = makeButton("▶️ Testar emissão");
        testBtn.setOnClickListener(v -> {
            if (b.pattern == null) {
                toast("Este botão ainda não tem código aprendido.");
            } else if (transmitPattern(b.pattern, b.freq)) {
                vibrateShort();
                toast("Emitindo \"" + b.name + "\"... aponte o celular para o aparelho.");
            }
        });
        box.addView(testBtn);

        Button deleteBtn = makeButton("🗑️ Excluir botão");
        deleteBtn.setTextColor(Color.parseColor("#FF8A80"));
        deleteBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Excluir botão")
                .setMessage("Excluir o botão \"" + b.name + "\" deste controle?")
                .setPositiveButton("Excluir", (d, w) -> {
                    Remote r = currentRemote();
                    if (r != null) r.buttons.remove(b);
                    saveData();
                    dialog.dismiss();
                    renderRemote();
                })
                .setNegativeButton("Cancelar", null)
                .show());
        box.addView(deleteBtn);

        dialog.show();
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTextColor(Color.parseColor("#9FD8FF"));
        t.setPadding(0, dp(12), 0, dp(2));
        return t;
    }

    // ---------- Controles / menu ----------

    private void showRemoteSelector() {
        List<String> items = new ArrayList<>();
        for (Remote r : remotes) {
            items.add((r.id.equals(selectedRemoteId) ? "● " : "○ ") + r.name
                    + "  (" + r.buttons.size() + " botões)");
        }
        items.add("➕ Novo controle");
        new AlertDialog.Builder(this)
                .setTitle("Meus controles")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which < remotes.size()) {
                        selectedRemoteId = remotes.get(which).id;
                        saveData();
                        renderRemote();
                    } else {
                        promptNewRemote();
                    }
                })
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void promptNewRemote() {
        EditText edit = new EditText(this);
        edit.setHint("Ex.: Ar-condicionado, Ventilador, TV do quarto");
        edit.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Novo controle")
                .setView(edit)
                .setPositiveButton("Criar", (d, w) -> {
                    String name = edit.getText().toString().trim();
                    Remote r = new Remote();
                    r.name = name.isEmpty() ? "Novo controle" : name;
                    remotes.add(r);
                    selectedRemoteId = r.id;
                    saveData();
                    setEditMode(true);
                    toast("Controle \"" + r.name + "\" criado. Toque em ➕ Novo botão.");
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void showMainMenu() {
        Remote r = currentRemote();
        String[] items = {
                "➕ Novo controle",
                "✏️ Renomear controle atual",
                "🗑️ Excluir controle atual",
                "📤 Exportar controles (backup)",
                "📥 Importar controles",
                "🩺 Diagnóstico da pecinha",
                "ℹ️ Como usar"
        };
        new AlertDialog.Builder(this)
                .setTitle(r == null ? "IR Studio Pro" : r.name)
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: promptNewRemote(); break;
                        case 1: promptRenameRemote(); break;
                        case 2: confirmDeleteRemote(); break;
                        case 3: showExport(); break;
                        case 4: showImport(); break;
                        case 5: showDiagnostic(); break;
                        case 6: showHelp(); break;
                    }
                })
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void promptRenameRemote() {
        Remote r = currentRemote();
        if (r == null) return;
        EditText edit = new EditText(this);
        edit.setText(r.name);
        edit.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Renomear controle")
                .setView(edit)
                .setPositiveButton("Salvar", (d, w) -> {
                    String name = edit.getText().toString().trim();
                    if (!name.isEmpty()) r.name = name;
                    saveData();
                    renderRemote();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmDeleteRemote() {
        Remote r = currentRemote();
        if (r == null) return;
        if (remotes.size() <= 1) {
            toast("Você precisa ter pelo menos um controle.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Excluir controle")
                .setMessage("Excluir o controle \"" + r.name + "\" e todos os botões dele?")
                .setPositiveButton("Excluir", (d, w) -> {
                    remotes.remove(r);
                    selectedRemoteId = remotes.get(0).id;
                    saveData();
                    renderRemote();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void showExport() {
        EditText edit = new EditText(this);
        edit.setText(exportJson());
        edit.setTextSize(12);
        edit.setTypeface(Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(edit);
        new AlertDialog.Builder(this)
                .setTitle("Backup dos controles")
                .setMessage("Copie este texto e guarde onde quiser. "
                        + "Para restaurar, use Importar e cole o texto.")
                .setView(scroll)
                .setPositiveButton("Copiar", (d, w) -> {
                    copyToClipboard("IR Studio Pro backup", edit.getText().toString());
                    toast("Backup copiado!");
                })
                .setNeutralButton("Compartilhar", (d, w) -> {
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_SUBJECT, "Backup IR Studio Pro");
                        send.putExtra(Intent.EXTRA_TEXT, edit.getText().toString());
                        startActivity(Intent.createChooser(send, "Compartilhar backup"));
                    } catch (Exception e) {
                        toast("Não foi possível compartilhar.");
                    }
                })
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void showImport() {
        EditText edit = new EditText(this);
        edit.setHint("Cole aqui o texto do backup");
        edit.setTextSize(12);
        edit.setTypeface(Typeface.MONOSPACE);
        edit.setMinLines(6);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(edit);
        new AlertDialog.Builder(this)
                .setTitle("Importar controles")
                .setMessage("Os controles do backup serão adicionados aos que você já tem.")
                .setView(scroll)
                .setPositiveButton("Importar", (d, w) -> {
                    try {
                        JSONObject root = new JSONObject(edit.getText().toString());
                        JSONArray arr = root.optJSONArray("remotes");
                        if (arr == null || arr.length() == 0) {
                            toast("Backup inválido: nenhum controle encontrado.");
                            return;
                        }
                        int added = 0;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject ro = arr.optJSONObject(i);
                            if (ro == null) continue;
                            Remote r = Remote.fromJson(ro);
                            r.id = UUID.randomUUID().toString();
                            for (Btn b : r.buttons) b.id = UUID.randomUUID().toString();
                            remotes.add(r);
                            added++;
                        }
                        saveData();
                        renderRemote();
                        toast(added + " controle(s) importado(s)!");
                    } catch (Exception e) {
                        toast("Não consegui ler esse backup. Confira se colou o texto inteiro.");
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Como usar")
                .setMessage("USAR: aponte o celular para o aparelho e toque numa tecla. "
                        + "O botão ↩️ Voltar da Minha TV já vem pronto para testar.\n\n"
                        + "EDITAR: toque em ✏️ Editar. Arraste os botões para onde quiser "
                        + "e toque num botão para mudar nome, emoji, tamanho e cor.\n\n"
                        + "APRENDER UMA TECLA: no modo edição, toque no botão e depois em "
                        + "\"Aprender código com a pecinha\". Plugue a pecinha USB-C, autorize, "
                        + "e espere a tela ficar verde dizendo AGORA (o celular vibra). "
                        + "Só então aperte a tecla do controle original bem pertinho "
                        + "da lente dela (5 a 10 cm), podendo apertar várias vezes "
                        + "durante a contagem. Teste e salve.\n\n"
                        + "OUTROS APARELHOS: toque no nome do controle, no topo, para trocar "
                        + "ou criar controles novos (ar-condicionado, ventilador...).\n\n"
                        + "A pecinha só é necessária na hora de aprender. Para usar, "
                        + "quem emite é o infravermelho do próprio celular.")
                .setPositiveButton("Entendi", null)
                .show();
    }

    // ---------- Aprender codigo ----------

    private void showLearnDialog(Btn target) {
        learningTarget = target;
        pendingPattern = null;
        learnArmed = false;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(10));

        learnStatusView = new TextView(this);
        learnStatusView.setTextSize(19);
        learnStatusView.setTextColor(Color.WHITE);
        learnStatusView.setGravity(Gravity.CENTER);
        learnStatusView.setPadding(dp(14), dp(14), dp(14), dp(14));
        box.addView(learnStatusView);

        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        pp.setMargins(0, dp(10), 0, dp(10));
        box.addView(progress, pp);

        learnRetryBtn = makeButton("🔄 Tentar de novo");
        learnRetryBtn.setOnClickListener(v -> {
            if (learnRequested) {
                // Nao reinicia a tentativa a cada toque: a janela de
                // captura continua aberta (esse era o problema na 2.1).
                log("Toque em Tentar de novo ignorado: tentativa ja em andamento.");
                toast("Já estou esperando a tecla... aperte quando eu disser AGORA!");
                return;
            }
            startLearning();
        });
        box.addView(learnRetryBtn);

        learnCancelBtn = makeButton("✖️ Cancelar tentativa");
        learnCancelBtn.setOnClickListener(v -> cancelLearningAttempt());
        box.addView(learnCancelBtn);

        learnTestBtn = makeButton("▶️ Testar código capturado");
        learnTestBtn.setEnabled(false);
        learnTestBtn.setAlpha(0.45f);
        learnTestBtn.setOnClickListener(v -> {
            if (pendingPattern != null && transmitPattern(pendingPattern, DEFAULT_FREQ)) {
                vibrateShort();
                toast("Emitindo... veja se o aparelho obedeceu.");
            }
        });
        box.addView(learnTestBtn);

        learnSaveBtn = makeButton("💾 Salvar código neste botão");
        learnSaveBtn.setEnabled(false);
        learnSaveBtn.setAlpha(0.45f);
        learnSaveBtn.setOnClickListener(v -> {
            if (pendingPattern != null && learningTarget != null) {
                learningTarget.pattern = pendingPattern;
                learningTarget.freq = DEFAULT_FREQ;
                saveData();
                renderRemote();
                toast("Código salvo no botão \"" + learningTarget.name + "\"! 🎉");
            }
        });
        box.addView(learnSaveBtn);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Aprender tecla: " + target.emoji + " " + target.name)
                .setView(box)
                .setNegativeButton("Fechar", (d, w) -> cancelLearning())
                .setOnDismissListener(d -> {
                    cancelLearning();
                    learnStatusView = null;
                    learnTestBtn = null;
                    learnSaveBtn = null;
                    learnRetryBtn = null;
                    learnCancelBtn = null;
                    renderRemote();
                })
                .create();
        dialog.show();
        // Tela acesa enquanto aprende: evita o Android suspender o USB.
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (dialog.getWindow() != null) {
                dialog.getWindow().addFlags(
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Exception ignored) {}
        setPreparingStatus();
        startLearning();
    }

    /** Cancela o aprendizado em andamento e devolve a pecinha ao idle. */
    private void cancelLearning() {
        boolean wasActive = learnRequested || learnArmed;
        learnGeneration++;
        learnRequested = false;
        learnArmed = false;
        learningTarget = null;
        try {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Exception ignored) {}
        if (wasActive) resetDongleAsync("aprendizado fechado/cancelado");
    }

    /** Cancela a tentativa atual sem fechar a janela de aprendizado. */
    private void cancelLearningAttempt() {
        if (!learnRequested) return;
        learnGeneration++;
        learnRequested = false;
        learnArmed = false;
        pendingPattern = null;
        log("Aprender tecla: tentativa cancelada pelo usuario.");
        resetDongleAsync("tentativa cancelada");
        setLearnStatus("Tentativa cancelada.\n"
                + "Quando estiver pronto, toque em Tentar de novo e só aperte "
                + "a tecla quando a tela disser AGORA.");
        refreshLearnButtons();
    }

    /** Tentar de novo so quando nao ha tentativa; Cancelar so durante. */
    private void refreshLearnButtons() {
        runOnUiThread(() -> {
            if (learnRetryBtn != null) {
                learnRetryBtn.setEnabled(!learnRequested);
                learnRetryBtn.setAlpha(learnRequested ? 0.45f : 1f);
            }
            if (learnCancelBtn != null) {
                learnCancelBtn.setEnabled(learnRequested);
                learnCancelBtn.setAlpha(learnRequested ? 1f : 0.45f);
            }
        });
    }

    private void setLearnStatus(String text) {
        setLearnStatusStyled(text, 0xFF37474F, 19);
    }

    private void setLearnStatusStyled(String text, int bgColor, int textSizeSp) {
        runOnUiThread(() -> {
            if (learnStatusView != null) {
                learnStatusView.setText(text);
                learnStatusView.setTextSize(textSizeSp);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(bgColor);
                bg.setCornerRadius(dp(14));
                learnStatusView.setBackground(bg);
            }
            if (diagStatusView != null) diagStatusView.setText(text);
        });
    }

    private void setPreparingStatus() {
        setLearnStatusStyled("⏳ Preparando a pecinha...\n"
                + "Ainda NÃO aperte a tecla.\n"
                + "Eu vibro o celular e aviso AGORA!", 0xFF6A4C00, 19);
    }

    private void setArmedStatus(long remainingMs) {
        long secs = Math.max(0, (remainingMs + 999) / 1000);
        setLearnStatusStyled("🎯 AGORA!\n"
                + "Aperte a tecla do controle bem pertinho da pecinha "
                + "(5 a 10 cm), mirando na lente.\n"
                + "Pode apertar várias vezes.  ⏱️ " + secs + "s",
                0xFF1B7A2E, 21);
    }

    private boolean dongleHealthy() {
        return connection != null && reading && isTiqiaa && handshakeDone
                && readThread != null && readThread.isAlive();
    }

    private void startLearning() {
        if (learnRequested) {
            log("startLearning ignorado: tentativa ja em andamento.");
            return;
        }
        shortCaptureCount = 0;
        startLearningAttempt();
    }

    private void startLearningAttempt() {
        final int gen = ++learnGeneration;
        learnRequested = true;
        learnArmed = false;
        pendingPattern = null;
        clearAssembly();
        runOnUiThread(() -> {
            if (learnTestBtn != null) { learnTestBtn.setEnabled(false); learnTestBtn.setAlpha(0.45f); }
            if (learnSaveBtn != null) { learnSaveBtn.setEnabled(false); learnSaveBtn.setAlpha(0.45f); }
        });
        refreshLearnButtons();
        log("Aprender tecla: nova tentativa (geracao " + gen + ").");
        if (dongleHealthy()) {
            armLearning(gen);
            return;
        }
        if (connection != null && reading && readThread != null
                && readThread.isAlive() && handshakeInProgress
                && System.currentTimeMillis() - handshakeStartedAt < 8000) {
            // Handshake em andamento: ele chama armLearning ao concluir.
            setPreparingStatus();
            return;
        }
        if (connection != null || reading) {
            // Aberta mas nao saudavel (thread morta, handshake travado etc.):
            // fecha e reabre do zero em vez de assumir que esta tudo bem.
            log("Aprender tecla: conexao anterior nao saudavel, reabrindo.");
            stopReading();
        }
        setLearnStatusStyled("🔌 Plugue a pecinha USB-C no celular.\n"
                + "Ainda NÃO aperte a tecla. Se aparecer uma janela pedindo "
                + "permissão USB, toque em permitir.", 0xFF6A4C00, 19);
        scanDevices(true);
        // O fim do handshake chama armLearning(gen) se learnRequested.
    }

    /**
     * Prepara a pecinha e arma a captura. Sequencia completa a cada
     * tentativa, sem assumir o estado anterior: C (cancela captura
     * anterior) -> L (idle/reset documentado) -> S (modo envio, como
     * na inicializacao do ZaZaRemote/tiqiaa_lirc) -> R (recepcao) ->
     * C -> O (pede captura). Cada comando espera resposta; se a
     * pecinha nao responder, tenta reconectar uma vez.
     */
    private void armLearning(final int gen) {
        if (!isTiqiaa || epOut == null || connection == null
                || readThread == null || !readThread.isAlive()) {
            learnRequested = false;
            refreshLearnButtons();
            setLearnStatus("A pecinha ainda não está pronta. "
                    + "Confira se está plugada e toque em Tentar de novo.");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                if (gen != learnGeneration || !learnRequested) return;
                synchronized (dongleSeqLock) {
                setPreparingStatus();
                clearAssembly();
                boolean responded = false;
                responded |= sendCmdAndWait('C', gen);
                if (gen != learnGeneration) return;
                responded |= sendCmdAndWait('L', gen);
                if (gen != learnGeneration) return;
                responded |= sendCmdAndWait('S', gen);
                if (gen != learnGeneration) return;
                boolean rOk = sendCmdAndWait('R', gen);
                responded |= rOk;
                if (gen != learnGeneration) return;
                responded |= sendCmdAndWait('C', gen);
                if (gen != learnGeneration) return;
                if (!responded) {
                    log("Aprender tecla: pecinha nao respondeu a preparacao.");
                    recoverDongle(gen, "sem resposta na preparacao");
                    return;
                }
                clearAssembly();
                log("Aprender tecla: pedindo captura (O)...");
                if (!sendTiqiaaCmd('O')) {
                    recoverDongle(gen, "falha ao enviar O");
                    return;
                }
                learnArmedAt = System.currentTimeMillis();
                learnDeadline = learnArmedAt + LEARN_WINDOW_MS;
                learnArmed = true;
                } // fim da sequencia de preparacao
                // Sinal claro do momento certo: vibra e tela verde grande.
                vibrateArmed();
                setArmedStatus(LEARN_WINDOW_MS);
                log(">>> AGORA! Aperte a tecla do controle apontando para a pecinha! "
                        + "Janela de " + (LEARN_WINDOW_MS / 1000) + "s com rearmes "
                        + "C->O a cada " + LEARN_REARM_MS + "ms (geracao " + gen + ").");
                // Janela longa e continua: rearma a captura (C -> O, a
                // cauda documentada da sequencia R->C->O) periodicamente,
                // sem reset completo, ate capturar ou expirar. Assim,
                // mesmo que um pedido O expire na pecinha, o proximo
                // rearm reabre a captura sem o usuario tocar em nada.
                long nextRearmAt = System.currentTimeMillis() + LEARN_REARM_MS;
                long lastShownSec = -1;
                while (gen == learnGeneration && learnArmed && learnRequested
                        && System.currentTimeMillis() < learnDeadline) {
                    long now = System.currentTimeMillis();
                    long remaining = learnDeadline - now;
                    long secs = (remaining + 999) / 1000;
                    if (secs != lastShownSec) {
                        lastShownSec = secs;
                        setArmedStatus(remaining);
                    }
                    if (now >= nextRearmAt && remaining > 1200) {
                        nextRearmAt = now + LEARN_REARM_MS;
                        boolean partial;
                        synchronized (assembly) { partial = assembly.size() > 0; }
                        if (!partial && gen == learnGeneration && learnArmed) {
                            synchronized (dongleSeqLock) {
                                if (gen == learnGeneration && learnArmed
                                        && learnRequested) {
                                    log("Rearmando captura (C -> O), restam "
                                            + secs + "s (geracao " + gen + ").");
                                    sendTiqiaaCmd('C');
                                    Thread.sleep(150);
                                    clearAssembly();
                                    if (!sendTiqiaaCmd('O')) {
                                        log("Falha ao rearmar captura (O).");
                                        recoverDongle(gen, "falha ao rearmar O");
                                        return;
                                    }
                                }
                            }
                        }
                    }
                    Thread.sleep(200);
                }
                if (gen == learnGeneration && learnArmed) {
                    learnArmed = false;
                    learnRequested = false;
                    refreshLearnButtons();
                    log("Aprender tecla: tempo esgotado sem captura. Resetando a pecinha.");
                    resetDongleAsync("tempo esgotado");
                    setLearnStatus("Tempo esgotado, não capturei nada ainda. 😕\n\n"
                            + "Dicas: deixe o controle a 5–10 cm da pecinha, "
                            + "mirando direto na lente dela; aperte a tecla "
                            + "várias vezes durante a contagem; se a pilha do "
                            + "controle estiver fraca, troque a pilha.\n\n"
                            + "Toque em Tentar de novo — não precisa replugar "
                            + "a pecinha.");
                }
            } catch (InterruptedException e) {
                log("Aprender tecla interrompido.");
            } catch (Exception e) {
                log("Aviso em Aprender tecla: " + e.getClass().getSimpleName());
                if (gen == learnGeneration && learnRequested && !learnArmed) {
                    recoverDongle(gen, "erro " + e.getClass().getSimpleName());
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** Envia um comando e espera ~350 ms por qualquer resposta. */
    private boolean sendCmdAndWait(char cmd, int gen) throws InterruptedException {
        int before = rxCount;
        log("Aprender tecla: enviando '" + cmd + "'...");
        boolean sent = sendTiqiaaCmd(cmd);
        Thread.sleep(350);
        boolean responded = rxCount > before;
        log("Aprender tecla: '" + cmd + "' enviado=" + sent
                + " respondeu=" + responded
                + " estado=" + lastDeviceState + " (geracao " + gen + ")");
        return sent && responded;
    }

    /**
     * Devolve a pecinha a um estado conhecido apos captura, tempo
     * esgotado ou cancelamento: C (cancela recepcao) e L (idle),
     * comandos documentados (L e o reset/deinit do tiqiaa_lirc).
     */
    private void resetDongleAsync(String reason) {
        if (!isTiqiaa || connection == null || epOut == null) return;
        Thread t = new Thread(() -> {
            try {
                synchronized (dongleSeqLock) {
                    log("Reset da pecinha (" + reason + "): C -> L...");
                    sendTiqiaaCmd('C');
                    Thread.sleep(300);
                    sendTiqiaaCmd('L');
                    Thread.sleep(300);
                    clearAssembly();
                    log("Reset da pecinha concluido (" + reason + ").");
                }
            } catch (Exception e) {
                log("Aviso no reset da pecinha: " + e.getClass().getSimpleName());
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /**
     * Reconecta uma vez por tentativa: fecha tudo, reabre o
     * dispositivo, refaz o handshake e o handshake rearma o
     * aprendizado. Se ja tentou nesta geracao, pede replugar.
     */
    private void recoverDongle(final int gen, String reason) {
        if (gen != learnGeneration || !learnRequested) return;
        if (recoveryGeneration == gen) {
            learnArmed = false;
            learnRequested = false;
            refreshLearnButtons();
            log("Reconectar ja foi tentado nesta tentativa (" + reason + ").");
            setLearnStatus("A pecinha não respondeu. 😕\n"
                    + "Desplugue e plugue a pecinha de novo e toque em Tentar de novo.\n"
                    + "Se continuar, copie o log em ☰ → Diagnóstico e me mande.");
            return;
        }
        recoveryGeneration = gen;
        learnArmed = false;
        log("Pecinha nao respondeu (" + reason + "). Reconectando uma vez...");
        setLearnStatus("A pecinha não respondeu. Reconectando...");
        Thread t = new Thread(() -> {
            try {
                stopReading();
                Thread.sleep(500);
                if (gen != learnGeneration || !learnRequested) return;
                scanDevices(true);
                // Se nao houver dispositivo, scanDevices avisa para plugar.
                // Se abrir, o handshake chama armLearning(gen).
            } catch (Exception e) {
                log("Aviso ao reconectar: " + e.getClass().getSimpleName());
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void clearAssembly() {
        synchronized (assembly) {
            assembly.reset();
            assemblyPackIdx = -1;
            assemblyFragCount = 0;
            assemblyNextFrag = 0;
        }
    }

    private void onCapturedPattern(int[] pattern, int rawCount) {
        // Invalida o vigia de tempo desta tentativa.
        learnArmed = false;
        learnRequested = false;
        learnGeneration++;
        shortCaptureCount = 0;
        pendingPattern = pattern;
        refreshLearnButtons();
        log("Codigo limpo para salvar/emitir: " + pattern.length
                + " tempos (captura bruta tinha " + rawCount + ").");
        resetDongleAsync("apos captura");
        runOnUiThread(() -> {
            setLearnStatus("Tecla capturada! 🎉 (" + pattern.length + " tempos)\n\n"
                    + "Toque em Testar apontando o celular para o aparelho. "
                    + "Se funcionar, toque em Salvar.");
            if (learnTestBtn != null) { learnTestBtn.setEnabled(true); learnTestBtn.setAlpha(1f); }
            if (learnSaveBtn != null) { learnSaveBtn.setEnabled(true); learnSaveBtn.setAlpha(1f); }
            vibrateShort();
        });
    }

    /**
     * Limpa os tempos capturados para emissao.
     * Heuristica da repeticao: muitos controles repetem o mesmo quadro
     * enquanto a tecla esta apertada, separados por uma pausa longa
     * (>= 6 ms). Se depois dessa pausa o sinal recomeca parecido com o
     * inicio (primeiros tempos semelhantes), guardamos so o primeiro
     * quadro. Pausas longas legitimas dentro de um quadro unico (ex.:
     * ar-condicionado) sao preservadas, porque o trecho seguinte nao
     * repete o inicio.
     */
    static int[] cleanPattern(List<Integer> signed) {
        List<Integer> vals = new ArrayList<>();
        List<Boolean> pulse = new ArrayList<>();
        for (int v : signed) {
            if (v == 0) continue;
            boolean p = v > 0;
            int d = Math.abs(v);
            int last = vals.size() - 1;
            if (last >= 0 && pulse.get(last) == p) {
                vals.set(last, vals.get(last) + d);
            } else {
                vals.add(d);
                pulse.add(p);
            }
        }
        // Comeca sempre com pulso.
        while (!vals.isEmpty() && !pulse.get(0)) {
            vals.remove(0);
            pulse.remove(0);
        }
        // Corta quadro repetido.
        for (int i = 1; i < vals.size(); i++) {
            if (!pulse.get(i) && vals.get(i) >= 6000 && i >= 10
                    && i + 6 < vals.size()) {
                boolean repeats = true;
                for (int k = 0; k < 6; k++) {
                    int a = vals.get(k);
                    int b = vals.get(i + 1 + k);
                    if (Math.abs(a - b) > Math.max(400, a * 0.35)) {
                        repeats = false;
                        break;
                    }
                }
                if (repeats) {
                    vals = new ArrayList<>(vals.subList(0, i));
                    pulse = new ArrayList<>(pulse.subList(0, i));
                    break;
                }
            }
        }
        // Termina com pulso (remove pausa final).
        while (!vals.isEmpty() && !pulse.get(pulse.size() - 1)) {
            vals.remove(vals.size() - 1);
            pulse.remove(pulse.size() - 1);
        }
        int n = Math.min(vals.size(), 2000);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = Math.max(1, vals.get(i));
        return out;
    }

    // ---------- Diagnostico ----------

    private void showDiagnostic() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));

        diagStatusView = new TextView(this);
        diagStatusView.setText(emitterInfoText());
        diagStatusView.setTextColor(Color.parseColor("#C8E6C9"));
        diagStatusView.setTextSize(15);
        box.addView(diagStatusView);

        LinearLayout row = new LinearLayout(this);
        Button scanBtn = makeButton("Procurar receptor");
        scanBtn.setOnClickListener(v -> scanDevices(true));
        Button permBtn = makeButton("Pedir permissão");
        permBtn.setOnClickListener(v -> requestPermissionForCurrent());
        row.addView(scanBtn, weightParams());
        row.addView(permBtn, weightParams());
        box.addView(row);

        LinearLayout row2 = new LinearLayout(this);
        Button copyBtn = makeButton("Copiar log");
        copyBtn.setOnClickListener(v -> {
            synchronized (logBuffer) {
                copyToClipboard("IR Studio Pro log", logBuffer.toString());
            }
            toast("Log copiado! Cole no WhatsApp.");
        });
        Button clearBtn = makeButton("Limpar log");
        clearBtn.setOnClickListener(v -> {
            synchronized (logBuffer) { logBuffer.setLength(0); }
            if (diagLogView != null) diagLogView.setText("");
            log("Log limpo.");
        });
        row2.addView(copyBtn, weightParams());
        row2.addView(clearBtn, weightParams());
        box.addView(row2);

        diagLogView = new TextView(this);
        diagLogView.setTextSize(13);
        diagLogView.setTypeface(Typeface.MONOSPACE);
        diagLogView.setTextColor(Color.parseColor("#E0E0E0"));
        diagLogView.setMovementMethod(new ScrollingMovementMethod());
        diagLogView.setBackgroundColor(Color.parseColor("#1B222B"));
        diagLogView.setPadding(dp(10), dp(10), dp(10), dp(10));
        synchronized (logBuffer) { diagLogView.setText(logBuffer.toString()); }
        diagScroll = new ScrollView(this);
        diagScroll.addView(diagLogView);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        sp.topMargin = dp(8);
        box.addView(diagScroll, sp);
        diagScroll.post(() -> diagScroll.fullScroll(ScrollView.FOCUS_DOWN));

        new AlertDialog.Builder(this)
                .setTitle("Diagnóstico da pecinha")
                .setView(box)
                .setPositiveButton("Fechar", null)
                .setOnDismissListener(d -> {
                    diagLogView = null;
                    diagScroll = null;
                    diagStatusView = null;
                })
                .show();
    }

    // ---------- Emissao IR ----------

    private boolean transmitPattern(int[] pattern, int freq) {
        if (pattern == null || pattern.length == 0) {
            toast("Este botão ainda não tem código aprendido.");
            return false;
        }
        try {
            ConsumerIrManager ir =
                    (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);
            if (ir == null || !ir.hasIrEmitter()) {
                toast("Este celular não tem emissor infravermelho. 😕");
                log("Emissao impossivel: sem emissor IR.");
                return false;
            }
            int useFreq = freq > 0 ? freq : DEFAULT_FREQ;
            try {
                ConsumerIrManager.CarrierFrequencyRange[] ranges = ir.getCarrierFrequencies();
                if (ranges != null && ranges.length > 0) {
                    boolean ok = false;
                    for (ConsumerIrManager.CarrierFrequencyRange r : ranges) {
                        if (useFreq >= r.getMinFrequency() && useFreq <= r.getMaxFrequency()) {
                            ok = true;
                            break;
                        }
                    }
                    if (!ok) useFreq = ranges[0].getMinFrequency();
                }
            } catch (Exception ignored) {}
            ir.transmit(useFreq, pattern);
            log("Emitido: " + pattern.length + " tempos a " + useFreq + " Hz.");
            return true;
        } catch (SecurityException e) {
            toast("Sem permissão para emitir infravermelho.");
            log("Emissao negada (TRANSMIT_IR).");
            return false;
        } catch (Exception e) {
            toast("Não foi possível emitir o código.");
            log("Erro ao emitir: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private String emitterInfoText() {
        try {
            ConsumerIrManager ir =
                    (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);
            if (ir == null || !ir.hasIrEmitter()) {
                return "Emissor infravermelho do celular: NÃO detectado.";
            }
            StringBuilder sb = new StringBuilder("Emissor infravermelho do celular: SIM.");
            try {
                ConsumerIrManager.CarrierFrequencyRange[] ranges = ir.getCarrierFrequencies();
                if (ranges != null && ranges.length > 0) {
                    sb.append(" Frequências: ");
                    for (int i = 0; i < ranges.length; i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(ranges[i].getMinFrequency() / 1000).append("-")
                                .append(ranges[i].getMaxFrequency() / 1000).append(" kHz");
                    }
                }
            } catch (Exception ignored) {}
            return sb.toString();
        } catch (Exception e) {
            return "Emissor infravermelho: não foi possível consultar.";
        }
    }

    private void vibrateShort() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(40,
                        VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                @SuppressWarnings("deprecation") long[] p = {0, 40};
                v.vibrate(p, -1);
            }
        } catch (Exception ignored) {}
    }

    /** Vibracao dupla e forte: sinal de que a captura esta armada. */
    private void vibrateArmed() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            long[] pattern = {0, 140, 90, 140};
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1));
            } else {
                @SuppressWarnings("deprecation") long[] p = pattern;
                v.vibrate(p, -1);
            }
        } catch (Exception ignored) {}
    }

    // ---------- USB ----------

    private void scanDevices(boolean askPermission) {
        if (usbManager == null) {
            log("UsbManager indisponivel.");
            return;
        }
        HashMap<String, UsbDevice> devices;
        try {
            devices = usbManager.getDeviceList();
        } catch (Exception e) {
            log("Erro getDeviceList: " + e.getClass().getSimpleName());
            return;
        }
        if (devices == null) devices = new HashMap<>();
        if (devices.isEmpty()) {
            currentDevice = null;
            log("Nenhum dispositivo USB encontrado.");
            if (learningTarget != null || learnRequested) {
                setLearnStatus("Plugue a pecinha USB-C no celular.\n"
                        + "Quando ela for reconhecida, eu aviso aqui.");
            }
            return;
        }
        log("Dispositivos USB encontrados: " + devices.size());
        UsbDevice chosen = null;
        for (UsbDevice device : devices.values()) {
            // Prefere a pecinha Tiqiaa, se houver mais de um dispositivo.
            if (device.getVendorId() == 0x10C4 && device.getProductId() == 0x8468) {
                chosen = device;
            } else if (chosen == null) {
                chosen = device;
            }
        }
        currentDevice = chosen;
        if (chosen != null) {
            if (dongleHealthy() && chosen.getDeviceName().equals(openedDeviceName)) {
                // Ja aberto e saudavel: nao reabre nem refaz handshake.
                log("Pecinha ja aberta e saudavel, mantendo a conexao.");
                if (learnRequested && !learnArmed) armLearning(learnGeneration);
                return;
            }
            try { describeDevice(chosen); } catch (Exception e) {
                log("Aviso ao descrever dispositivo: " + e.getClass().getSimpleName());
            }
            if (safeHasPermission(chosen)) {
                log("Permissao ja concedida. Abrindo dispositivo...");
                openAndRead(chosen);
            } else if (askPermission) {
                requestPermissionForCurrent();
            } else {
                log("Sem permissao ainda para o receptor USB.");
            }
        }
    }

    private boolean safeHasPermission(UsbDevice device) {
        try {
            return usbManager != null && device != null && usbManager.hasPermission(device);
        } catch (Exception e) {
            return false;
        }
    }

    private void describeDevice(UsbDevice device) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- Dispositivo ---\n");
        sb.append("Nome: ").append(device.getDeviceName()).append("\n");
        sb.append("VID: ").append(hex4(device.getVendorId()))
                .append("  PID: ").append(hex4(device.getProductId())).append("\n");
        sb.append("Fabricante: ").append(safe(device.getManufacturerName())).append("\n");
        sb.append("Produto: ").append(safe(device.getProductName())).append("\n");
        sb.append("Interfaces: ").append(device.getInterfaceCount()).append("\n");
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            sb.append(" Interface ").append(i)
                    .append(" id=").append(iface.getId())
                    .append(" classe=").append(iface.getInterfaceClass())
                    .append(" subclasse=").append(iface.getInterfaceSubclass())
                    .append(" protocolo=").append(iface.getInterfaceProtocol())
                    .append("\n");
            for (int e = 0; e < iface.getEndpointCount(); e++) {
                UsbEndpoint ep = iface.getEndpoint(e);
                sb.append("   Endpoint ").append(e)
                        .append(" endereco=0x")
                        .append(Integer.toHexString(ep.getAddress()).toUpperCase(Locale.US))
                        .append(" direcao=")
                        .append(ep.getDirection() == UsbConstants.USB_DIR_IN ? "IN" : "OUT")
                        .append(" tipo=").append(endpointTypeName(ep.getType()))
                        .append(" maxPacket=").append(ep.getMaxPacketSize())
                        .append("\n");
            }
        }
        log(sb.toString());
    }

    private void requestPermissionForCurrent() {
        if (usbManager == null) return;
        if (currentDevice == null) {
            scanDevices(false);
            if (currentDevice == null) {
                setLearnStatus("Plugue a pecinha USB-C primeiro.");
                return;
            }
        }
        if (safeHasPermission(currentDevice)) {
            log("Permissao ja estava concedida.");
            openAndRead(currentDevice);
            return;
        }
        Intent intent = new Intent(ACTION_USB_PERMISSION);
        intent.setPackage(getPackageName());
        PendingIntent pendingIntent = PendingIntent.getBroadcast(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        log("Pedindo permissao USB... autorize na janela que aparecer.");
        setLearnStatus("Autorize o uso da pecinha na janela que apareceu na tela.");
        try {
            usbManager.requestPermission(currentDevice, pendingIntent);
        } catch (Exception e) {
            log("Erro requestPermission: " + e.getClass().getSimpleName());
        }
    }

    private synchronized void openAndRead(UsbDevice device) {
        if (device != null && device.getDeviceName().equals(openedDeviceName)
                && connection != null && reading && readThread != null
                && readThread.isAlive()) {
            if (handshakeDone) {
                log("Receptor ja aberto e ouvindo.");
                if (learnRequested && !learnArmed) armLearning(learnGeneration);
                return;
            }
            if (handshakeInProgress
                    && System.currentTimeMillis() - handshakeStartedAt < 8000) {
                log("Receptor aberto, handshake em andamento.");
                return;
            }
            log("Handshake anterior nao concluiu; reabrindo o receptor.");
        }
        stopReading();
        try {
            connection = usbManager == null ? null : usbManager.openDevice(device);
        } catch (Exception e) {
            connection = null;
            log("Erro openDevice: " + e.getClass().getSimpleName());
        }
        if (connection == null) {
            log("openDevice retornou nulo (sem permissao ou dispositivo ocupado).");
            if (learningTarget != null) {
                learnGeneration++;
                learnRequested = false;
                learnArmed = false;
                refreshLearnButtons();
            }
            setLearnStatus("Não consegui abrir a pecinha. "
                    + "Desplugue, plugue de novo e toque em Tentar de novo.");
            return;
        }
        log("Dispositivo aberto com sucesso.");

        UsbInterface chosenIface = null;
        UsbEndpoint chosenEp = null;
        UsbEndpoint chosenOut = null;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            for (int e = 0; e < iface.getEndpointCount(); e++) {
                UsbEndpoint ep = iface.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK
                        && ep.getType() != UsbConstants.USB_ENDPOINT_XFER_INT) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN && chosenEp == null) {
                    chosenIface = iface;
                    chosenEp = ep;
                } else if (ep.getDirection() == UsbConstants.USB_DIR_OUT && chosenOut == null) {
                    chosenOut = ep;
                    if (chosenIface == null) chosenIface = iface;
                }
            }
        }
        epIn = chosenEp;
        epOut = chosenOut;
        claimedInterface = chosenIface;
        isTiqiaa = device.getVendorId() == 0x10C4 && device.getProductId() == 0x8468;
        openedDeviceName = device.getDeviceName();
        handshakeDone = false;
        if (isTiqiaa) {
            log("Pecinha Tiqiaa Tview reconhecida (VID 0x10C4 / PID 0x8468). "
                    + "Endpoint OUT: " + (epOut == null ? "NAO encontrado"
                    : "0x" + Integer.toHexString(epOut.getAddress()).toUpperCase(Locale.US)));
        }
        if (chosenEp == null) {
            log("Nenhum endpoint IN bulk/interrupt encontrado.");
            setLearnStatus("A pecinha abriu, mas não achei o canal de entrada dela.");
            return;
        }

        boolean claimed = false;
        try {
            claimed = connection.claimInterface(chosenIface, true);
        } catch (Exception e) {
            log("Erro claimInterface: " + e.getClass().getSimpleName());
        }
        log("claimInterface(interface " + chosenIface.getId() + ") = " + claimed);

        if (chosenIface.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA
                || chosenIface.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) {
            try {
                byte[] lineCoding = new byte[]{(byte) 0x80, 0x25, 0x00, 0x00, 0, 0, 8};
                int r = connection.controlTransfer(0x21, 0x20, 0, chosenIface.getId(),
                        lineCoding, lineCoding.length, 1000);
                log("CDC SET_LINE_CODING 9600 8N1 -> " + r);
                int r2 = connection.controlTransfer(0x21, 0x22, 0x03, chosenIface.getId(),
                        null, 0, 1000);
                log("CDC SET_CONTROL_LINE_STATE -> " + r2);
            } catch (Exception e) {
                log("Aviso CDC: " + e.getClass().getSimpleName());
            }
        }

        final UsbEndpoint ep = chosenEp;
        final UsbDeviceConnection conn = connection;
        reading = true;
        clearAssembly();
        if (learningTarget != null || learnRequested) {
            setLearnStatus("Pecinha reconhecida! Conversando com ela...");
        }
        log("Comecando a ler do endpoint 0x"
                + Integer.toHexString(ep.getAddress()).toUpperCase(Locale.US)
                + " (" + endpointTypeName(ep.getType()) + ").");

        readThread = new Thread(() -> {
            byte[] buffer = new byte[Math.max(64, ep.getMaxPacketSize())];
            int rapidErrors = 0;
            String deathReason = null;
            while (reading && connection == conn) {
                int n;
                long started = System.currentTimeMillis();
                try {
                    n = conn.bulkTransfer(ep, buffer, buffer.length, 1000);
                } catch (Exception e) {
                    deathReason = "excecao " + e.getClass().getSimpleName();
                    log("Erro na leitura USB: " + e.getClass().getSimpleName());
                    break;
                }
                long elapsed = System.currentTimeMillis() - started;
                if (n > 0) {
                    rapidErrors = 0;
                    lastRxAt = System.currentTimeMillis();
                    rxCount++;
                    log("RECEBIDO " + n + " bytes: " + toHex(buffer, n)
                            + "  | ASCII: " + toAscii(buffer, n));
                    try { handleIncoming(buffer, n); } catch (Exception e) {
                        log("Aviso ao interpretar pacote: " + e.getClass().getSimpleName());
                    }
                } else {
                    // n < 0 apos ~1 s e so timeout (normal, sem dados).
                    // Erros imediatos em sequencia indicam endpoint
                    // travado ou desconexao silenciosa.
                    if (elapsed < 150) {
                        rapidErrors++;
                        if (rapidErrors == 1 || rapidErrors % 10 == 0) {
                            log("Leitura USB retornou " + n + " em " + elapsed
                                    + " ms (erro rapido " + rapidErrors + ").");
                        }
                        if (rapidErrors >= 20) {
                            deathReason = "endpoint travado/desconectado ("
                                    + rapidErrors + " erros rapidos)";
                            break;
                        }
                        try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                    } else {
                        rapidErrors = 0;
                    }
                }
            }
            log("Leitura encerrada" + (deathReason != null
                    ? " por falha: " + deathReason : "") + ".");
            if (deathReason != null && connection == conn) {
                // Morte inesperada: nao deixar flags dizendo que esta
                // tudo bem. Recupera uma vez se estava aprendendo.
                reading = false;
                handshakeDone = false;
                handshakeInProgress = false;
                learnArmed = false;
                if (learnRequested) {
                    recoverDongle(learnGeneration, "leitura USB morreu: " + deathReason);
                } else if (learningTarget != null) {
                    setLearnStatus("A conexão com a pecinha caiu. "
                            + "Toque em Tentar de novo.");
                }
            }
        });
        readThread.setDaemon(true);
        readThread.start();

        if (isTiqiaa && epOut != null) {
            Thread hs = new Thread(this::tiqiaaHandshake);
            hs.setDaemon(true);
            hs.start();
        } else if (learningTarget != null) {
            setLearnStatus("Ouvindo... Aperte a tecla do controle apontando para a pecinha agora!");
        }
    }

    // ---------- Protocolo Tiqiaa Tview ----------

    private void tiqiaaHandshake() {
        final int hsGen = ++handshakeGeneration;
        handshakeInProgress = true;
        handshakeStartedAt = System.currentTimeMillis();
        try {
            Thread.sleep(250);
            // L (idle) e o reset/deinit documentado; depois a sequencia
            // conhecida V -> S -> R -> C, conferindo respostas.
            boolean responded = false;
            synchronized (dongleSeqLock) {
            String[] steps = {"L:idle/reset", "V:versao", "S:modo envio",
                    "R:modo recepcao", "C:cancela captura anterior"};
            for (String step : steps) {
                if (hsGen != handshakeGeneration || connection == null) return;
                char cmd = step.charAt(0);
                int before = rxCount;
                log("Handshake Tiqiaa: " + step.substring(2) + " (" + cmd + ")...");
                boolean sent = sendTiqiaaCmd(cmd);
                Thread.sleep(450);
                boolean resp = rxCount > before;
                responded |= resp;
                log("Handshake Tiqiaa: '" + cmd + "' enviado=" + sent
                        + " respondeu=" + resp + " estado=" + lastDeviceState);
            }
            } // fim da sequencia do handshake
            if (hsGen != handshakeGeneration) return;
            handshakeInProgress = false;
            if (!responded) {
                handshakeDone = false;
                log("Handshake Tiqiaa: pecinha nao respondeu a nenhum comando.");
                if (learnRequested) {
                    recoverDongle(learnGeneration, "handshake sem resposta");
                } else if (learningTarget != null) {
                    setLearnStatus("A pecinha não respondeu. Desplugue e plugue de novo "
                            + "e toque em Tentar de novo.");
                }
                return;
            }
            handshakeDone = true;
            log("Handshake concluido. Pecinha pronta!");
            if (learnRequested && !learnArmed) {
                armLearning(learnGeneration);
            }
        } catch (InterruptedException e) {
            log("Handshake interrompido.");
        } catch (Exception e) {
            log("Aviso no handshake: " + e.getClass().getSimpleName());
        } finally {
            if (hsGen == handshakeGeneration) handshakeInProgress = false;
        }
    }

    private synchronized boolean sendTiqiaaCmd(char cmd) {
        byte[] data = new byte[]{'S', 'T', 0, (byte) cmd, 'E', 'N'};
        cmdIdCounter = (cmdIdCounter % 0x7F) + 1;
        data[2] = (byte) cmdIdCounter;
        return sendTiqiaaPacket(data, "comando '" + cmd + "' id=" + cmdIdCounter);
    }

    private synchronized boolean sendTiqiaaPacket(byte[] data, String label) {
        if (connection == null || epOut == null) {
            log("Nao foi possivel enviar " + label + ": sem conexao/endpoint OUT.");
            return false;
        }
        int fragCount = (data.length + 55) / 56;
        packCounter = (packCounter % 15) + 1;
        for (int i = 0; i < fragCount; i++) {
            int off = i * 56;
            int fragSize = Math.min(56, data.length - off);
            byte[] frame = new byte[5 + fragSize];
            frame[0] = 2;
            frame[1] = (byte) (fragSize + 3);
            frame[2] = (byte) packCounter;
            frame[3] = (byte) fragCount;
            frame[4] = (byte) (i + 1);
            System.arraycopy(data, off, frame, 5, fragSize);
            int sent;
            try {
                sent = connection.bulkTransfer(epOut, frame, frame.length, 1000);
            } catch (Exception e) {
                log("Erro ao enviar " + label + ": " + e.getClass().getSimpleName());
                return false;
            }
            log("ENVIADO " + label + " frag " + (i + 1) + "/" + fragCount
                    + " (" + sent + " bytes): " + toHex(frame, frame.length));
            if (sent < 0) {
                log("Envio de " + label + " retornou erro (" + sent + ").");
                return false;
            }
        }
        return true;
    }

    private void handleIncoming(byte[] buffer, int n) {
        if (!isTiqiaa || n < 5 || buffer[0] != 1) return;
        int fragSize = (buffer[1] & 0xFF) - 3;
        int packIdx = buffer[2] & 0xFF;
        int fragCount = buffer[3] & 0xFF;
        int fragIdx = buffer[4] & 0xFF;
        if (fragSize < 0) fragSize = 0;
        if (fragSize > n - 5) fragSize = n - 5;
        byte[] complete = null;
        synchronized (assembly) {
            if (fragIdx <= 1) {
                // Comeco de pacote novo: descarta parcial anterior.
                assembly.reset();
                assemblyPackIdx = packIdx;
                assemblyFragCount = fragCount;
                assemblyNextFrag = 1;
            }
            if (packIdx != assemblyPackIdx || fragCount != assemblyFragCount
                    || fragIdx != assemblyNextFrag) {
                log("Fragmento fora de sequencia descartado (pacote " + packIdx
                        + ", frag " + fragIdx + "/" + fragCount
                        + "; esperado pacote " + assemblyPackIdx
                        + ", frag " + assemblyNextFrag + "/" + assemblyFragCount + ").");
                assembly.reset();
                assemblyPackIdx = -1;
                assemblyFragCount = 0;
                assemblyNextFrag = 0;
                return;
            }
            assembly.write(buffer, 5, fragSize);
            assemblyNextFrag++;
            if (fragCount <= 1 || fragIdx >= fragCount) {
                complete = assembly.toByteArray();
                assembly.reset();
                assemblyPackIdx = -1;
                assemblyFragCount = 0;
                assemblyNextFrag = 0;
            } else {
                log("Fragmento " + fragIdx + "/" + fragCount + " recebido, aguardando o resto...");
            }
        }
        if (complete != null) interpretTiqiaaPacket(complete);
    }

    private void interpretTiqiaaPacket(byte[] pkt) {
        int st = -1, en = -1;
        for (int i = 0; i + 1 < pkt.length; i++) {
            if (pkt[i] == 'S' && pkt[i + 1] == 'T') { st = i; break; }
        }
        for (int i = pkt.length - 2; i >= 0; i--) {
            if (pkt[i] == 'E' && pkt[i + 1] == 'N') { en = i; break; }
        }
        if (st < 0 || en < st + 4) {
            log("Pacote montado sem ST/EN (" + pkt.length + " bytes): " + toHex(pkt, pkt.length));
            return;
        }
        int id = pkt[st + 2] & 0xFF;
        char cmd = (char) (pkt[st + 3] & 0xFF);
        int payloadOff = st + 4;
        int payloadLen = en - payloadOff;
        switch (cmd) {
            case 'V': {
                StringBuilder sb = new StringBuilder();
                for (int i = payloadOff; i < en; i++) {
                    char c = (char) (pkt[i] & 0xFF);
                    sb.append(c >= 32 && c < 127 ? c : '.');
                }
                log("RESPOSTA versao (V) id=" + id + ": " + sb);
                break;
            }
            case 'D': {
                long now = System.currentTimeMillis();
                if (!learnArmed || now < learnArmedAt
                        || now > learnDeadline + 2000) {
                    // Captura atrasada de tentativa anterior (ou tecla
                    // apertada fora do aprendizado): nao confunde a atual.
                    log("Pacote D ignorado fora do aprendizado armado (id=" + id
                            + ", " + payloadLen + " bytes).");
                    break;
                }
                log(">>> CODIGO IR CAPTURADO! (pacote D id=" + id + ", "
                        + payloadLen + " bytes de tempos)");
                List<Integer> signed = decodeIrTimings(pkt, payloadOff, payloadLen);
                int[] cleaned = cleanPattern(signed);
                if (cleaned.length >= 4) {
                    onCapturedPattern(cleaned, signed.size());
                } else {
                    shortCaptureCount++;
                    log("Captura muito curta, ignorada (" + shortCaptureCount
                            + "); janela continua armada.");
                    if (learningTarget != null && shortCaptureCount <= 5
                            && System.currentTimeMillis() < learnDeadline) {
                        // Nao desarma nem reprepara: o proximo rearm
                        // C->O reabre a captura dentro da mesma janela.
                        setArmedStatus(learnDeadline - System.currentTimeMillis());
                    } else if (learningTarget != null) {
                        learnArmed = false;
                        learnRequested = false;
                        learnGeneration++;
                        refreshLearnButtons();
                        resetDongleAsync("capturas curtas repetidas");
                        setLearnStatus("Só capturei sinais muito curtos. 😕\n"
                                + "Confira a mira na lente, aproxime bem o controle "
                                + "(5 a 10 cm) e toque em Tentar de novo.");
                    }
                }
                break;
            }
            case 'S': case 'R': case 'C': case 'L': case 'O': case 'H': {
                int state = payloadLen > 0 ? (pkt[payloadOff] & 0xFF) : -1;
                lastDeviceState = state;
                log("RESPOSTA '" + cmd + "' id=" + id + " estado=" + state
                        + " (3=idle, 9=envio, 19=recepcao)");
                break;
            }
            default:
                log("RESPOSTA desconhecida '" + cmd + "' id=" + id
                        + " payload=" + payloadLen + " bytes");
        }
    }

    private List<Integer> decodeIrTimings(byte[] pkt, int off, int len) {
        List<Integer> signed = new ArrayList<>();
        for (int i = off; i < off + len; i++) {
            int b = pkt[i] & 0xFF;
            boolean pulse = (b & 0x80) != 0;
            int us = (b & 0x7F) * 16;
            if (us == 0) continue;
            int v = pulse ? us : -us;
            int last = signed.size() - 1;
            if (last >= 0 && (signed.get(last) > 0) == pulse) {
                signed.set(last, signed.get(last) + v);
            } else {
                signed.add(v);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Tempos do sinal (microssegundos, + = pulso, - = pausa):\n");
        for (int i = 0; i < signed.size(); i++) {
            if (i > 0) sb.append(", ");
            int v = signed.get(i);
            sb.append(v > 0 ? "+" : "-").append(Math.abs(v));
        }
        log(sb.toString());
        log("Total bruto: " + signed.size() + " tempos.");
        return signed;
    }

    private synchronized void stopReading() {
        reading = false;
        handshakeDone = false;
        handshakeInProgress = false;
        handshakeGeneration++;
        learnArmed = false;
        clearAssembly();
        if (readThread != null) {
            readThread.interrupt();
            readThread = null;
        }
        if (connection != null) {
            if (claimedInterface != null) {
                try { connection.releaseInterface(claimedInterface); }
                catch (Exception ignored) {}
            }
            try { connection.close(); } catch (Exception ignored) {}
            connection = null;
        }
        claimedInterface = null;
        epIn = null;
        epOut = null;
        openedDeviceName = null;
    }

    // ---------- Utilidades ----------

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15);
        b.setAllCaps(false);
        return b;
    }

    private LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        return p;
    }

    private LinearLayout.LayoutParams wrapParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        return p;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String text) {
        runOnUiThread(() -> Toast.makeText(this, text, Toast.LENGTH_LONG).show());
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
        } catch (Exception ignored) {}
    }

    private void log(String message) {
        String line = "[" + timeFmt.format(new Date()) + "] " + message + "\n";
        synchronized (logBuffer) {
            logBuffer.append(line);
            if (logBuffer.length() > 200000) {
                logBuffer.delete(0, logBuffer.length() - 200000);
            }
        }
        runOnUiThread(() -> {
            if (diagLogView != null) {
                diagLogView.append(line);
                if (diagScroll != null) {
                    diagScroll.post(() -> diagScroll.fullScroll(ScrollView.FOCUS_DOWN));
                }
            }
        });
    }

    private String safe(String s) {
        return s == null ? "(sem nome)" : s;
    }

    private String hex4(int value) {
        return String.format(Locale.US, "0x%04X", value);
    }

    private String toHex(byte[] data, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", data[i]));
        }
        return sb.toString();
    }

    private String toAscii(byte[] data, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            char c = (char) (data[i] & 0xFF);
            sb.append(c >= 32 && c < 127 ? c : '.');
        }
        return sb.toString();
    }

    private String endpointTypeName(int type) {
        switch (type) {
            case UsbConstants.USB_ENDPOINT_XFER_CONTROL: return "CONTROL";
            case UsbConstants.USB_ENDPOINT_XFER_ISOC: return "ISOCHRONOUS";
            case UsbConstants.USB_ENDPOINT_XFER_BULK: return "BULK";
            case UsbConstants.USB_ENDPOINT_XFER_INT: return "INTERRUPT";
            default: return "tipo " + type;
        }
    }
}
