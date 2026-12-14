package com.leandro.irstudiopro;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.hardware.ConsumerIrManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String ACTION_USB_PERMISSION =
            "com.leandro.irstudiopro.USB_PERMISSION";

    private UsbManager usbManager;
    private UsbDevice currentDevice;
    private UsbDeviceConnection connection;
    private Thread readThread;
    private volatile boolean reading = false;
    // Protocolo Tiqiaa Tview (VID 0x10C4 / PID 0x8468), documentado por XenRE
    // (Habr 2020) e pelo driver LIRC tiqiaa_lirc: pacotes "ST" cmdId cmd "EN"
    // fragmentados em blocos de ate 56 bytes com cabecalho de 5 bytes.
    private UsbEndpoint epIn;
    private UsbEndpoint epOut;
    private boolean isTiqiaa = false;
    private String openedDeviceName = null;
    private int cmdIdCounter = 0;
    private int packCounter = 0;
    private final ByteArrayOutputStream assembly = new ByteArrayOutputStream();

    private TextView statusView;
    private TextView infoView;
    private TextView logView;
    private ScrollView logScroll;
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat timeFmt =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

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
                    setStatus("Permissao USB negada. Toque em \"Pedir permissao\" e autorize.");
                    log("Permissao USB NEGADA pelo usuario/sistema.");
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                UsbDevice device = getDeviceFromIntent(intent);
                log("Dispositivo USB conectado: "
                        + (device != null ? device.getDeviceName() : "?"));
                scanDevices(true);
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                log("Dispositivo USB desconectado.");
                stopReading();
                setStatus("Receptor desconectado. Plugue a pecinha USB-C.");
            }
          } catch (Exception e) {
            try { log("Aviso no evento USB: " + e.getClass().getSimpleName()); } catch (Exception ignored) {}
          }
        }
    };

    private UsbDevice getDeviceFromIntent(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(
                    UsbManager.EXTRA_DEVICE, UsbDevice.class);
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
                    + e.getClass().getSimpleName() + "). Use o botao Procurar.");
        }

        showIrEmitterInfo();
        log("IR Studio Pro - versao de teste 1.3 (protocolo Tiqiaa Tview: handshake + aprender tecla)");
        try {
            scanDevices(false);
        } catch (Exception e) {
            log("Aviso ao procurar USB na abertura: " + e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onDestroy() {
        stopReading();
        try {
            unregisterReceiver(usbReceiver);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    // ---------- Interface ----------

    private void buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#101418"));
        root.setPadding(pad, pad, pad, pad);
        // Android 15+ (targetSdk 35+) forca edge-to-edge: soma os insets das
        // barras do sistema ao padding para a UI nao ficar sob elas.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(pad + insets.getSystemWindowInsetLeft(),
                    pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(),
                    pad + insets.getSystemWindowInsetBottom());
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("IR Studio Pro");
        title.setTextSize(28);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Teste do receptor infravermelho USB-C");
        subtitle.setTextSize(16);
        subtitle.setTextColor(Color.parseColor("#9FD8FF"));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(18);
        statusView.setTextColor(Color.parseColor("#FFE082"));
        statusView.setPadding(0, 0, 0, dp(10));
        root.addView(statusView);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button scanBtn = makeButton("Procurar receptor USB");
        scanBtn.setOnClickListener(v -> scanDevices(true));
        Button permBtn = makeButton("Pedir permissao");
        permBtn.setOnClickListener(v -> requestPermissionForCurrent());
        row1.addView(scanBtn, weightParams());
        row1.addView(permBtn, weightParams());
        root.addView(row1);

        Button learnBtn = makeButton("\uD83D\uDD34 Aprender tecla");
        learnBtn.setTextSize(20);
        learnBtn.setOnClickListener(v -> learnKey());
        LinearLayout.LayoutParams learnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        learnParams.setMargins(dp(4), dp(8), dp(4), dp(8));
        root.addView(learnBtn, learnParams);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button clearBtn = makeButton("Limpar log");
        clearBtn.setOnClickListener(v -> {
            logBuffer.setLength(0);
            logView.setText("");
            log("Log limpo.");
        });
        Button copyBtn = makeButton("Copiar log");
        copyBtn.setOnClickListener(v -> copyLog());
        row2.addView(clearBtn, weightParams());
        row2.addView(copyBtn, weightParams());
        root.addView(row2);

        infoView = new TextView(this);
        infoView.setTextSize(15);
        infoView.setTextColor(Color.parseColor("#C8E6C9"));
        infoView.setPadding(0, dp(12), 0, dp(8));
        root.addView(infoView);

        TextView logTitle = new TextView(this);
        logTitle.setText("Log de dados recebidos:");
        logTitle.setTextSize(16);
        logTitle.setTextColor(Color.WHITE);
        root.addView(logTitle);

        logView = new TextView(this);
        logView.setTextSize(14);
        logView.setTextColor(Color.parseColor("#E0E0E0"));
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setMovementMethod(new ScrollingMovementMethod());
        logView.setBackgroundColor(Color.parseColor("#1B222B"));
        logView.setPadding(dp(10), dp(10), dp(10), dp(10));

        logScroll = new ScrollView(this);
        logScroll.addView(logView);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = dp(6);
        root.addView(logScroll, scrollParams);

        setContentView(root);
    }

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

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText(text));
    }

    private void log(String message) {
        String line = "[" + timeFmt.format(new Date()) + "] " + message + "\n";
        synchronized (logBuffer) {
            logBuffer.append(line);
        }
        runOnUiThread(() -> {
            logView.append(line);
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void copyLog() {
        ClipboardManager cm =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        String text;
        synchronized (logBuffer) {
            text = logBuffer.toString();
        }
        try {
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("IR Studio Pro log", text));
            }
            Toast.makeText(this, "Log copiado! Cole no WhatsApp.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Nao foi possivel copiar o log.",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---------- Emissor IR do celular ----------

    private void showIrEmitterInfo() {
        StringBuilder sb = new StringBuilder();
        try {
            ConsumerIrManager ir =
                    (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);
            if (ir == null || !ir.hasIrEmitter()) {
                sb.append("Emissor infravermelho do celular: NAO detectado.\n");
            } else {
                sb.append("Emissor infravermelho do celular: SIM, detectado.\n");
                try {
                    ConsumerIrManager.CarrierFrequencyRange[] ranges =
                            ir.getCarrierFrequencies();
                    if (ranges != null && ranges.length > 0) {
                        sb.append("Frequencias suportadas: ");
                        for (int i = 0; i < ranges.length; i++) {
                            if (i > 0) sb.append(", ");
                            sb.append(ranges[i].getMinFrequency() / 1000)
                                    .append("-")
                                    .append(ranges[i].getMaxFrequency() / 1000)
                                    .append(" kHz");
                        }
                        sb.append("\n");
                    }
                } catch (SecurityException e) {
                    sb.append("Frequencias: sem permissao para consultar (TRANSMIT_IR).\n");
                } catch (Exception e) {
                    sb.append("Frequencias: nao foi possivel consultar (")
                            .append(e.getClass().getSimpleName()).append(").\n");
                }
            }
        } catch (SecurityException e) {
            sb.append("Emissor infravermelho: sem permissao para consultar (TRANSMIT_IR).\n");
        } catch (Exception e) {
            sb.append("Emissor infravermelho: nao foi possivel consultar (")
                    .append(e.getClass().getSimpleName()).append(").\n");
        }
        try {
            infoView.setText(sb.toString());
        } catch (Exception ignored) {
        }
    }

    // ---------- USB ----------

    private void scanDevices(boolean askPermission) {
        if (usbManager == null) {
            setStatus("USB nao disponivel neste aparelho.");
            log("UsbManager indisponivel.");
            return;
        }
        HashMap<String, UsbDevice> devices;
        try {
            devices = usbManager.getDeviceList();
        } catch (Exception e) {
            setStatus("Erro ao procurar receptor USB.");
            log("Erro getDeviceList: " + e.getClass().getSimpleName());
            return;
        }
        if (devices == null) devices = new HashMap<>();
        if (devices.isEmpty()) {
            currentDevice = null;
            setStatus("Nenhum receptor USB conectado. Plugue a pecinha USB-C no celular.");
            log("Nenhum dispositivo USB encontrado.");
            return;
        }
        log("Dispositivos USB encontrados: " + devices.size());
        UsbDevice chosen = null;
        for (UsbDevice device : devices.values()) {
            try { describeDevice(device); } catch (Exception e) {
                log("Aviso ao descrever dispositivo: " + e.getClass().getSimpleName());
            }
            if (chosen == null) chosen = device;
        }
        currentDevice = chosen;
        if (chosen != null) {
            setStatus("Receptor encontrado: " + safe(chosen.getProductName())
                    + " (VID " + hex4(chosen.getVendorId())
                    + " / PID " + hex4(chosen.getProductId()) + ")");
            if (safeHasPermission(chosen)) {
                log("Permissao ja concedida. Abrindo dispositivo...");
                openAndRead(chosen);
            } else if (askPermission) {
                requestPermissionForCurrent();
            } else {
                log("Sem permissao ainda. Toque em \"Pedir permissao\".");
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
        sb.append("Classe: ").append(device.getDeviceClass())
                .append("  Subclasse: ").append(device.getDeviceSubclass())
                .append("  Protocolo: ").append(device.getDeviceProtocol()).append("\n");
        sb.append("Interfaces: ").append(device.getInterfaceCount()).append("\n");
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            sb.append(" Interface ").append(i)
                    .append(" id=").append(iface.getId())
                    .append(" classe=").append(iface.getInterfaceClass())
                    .append(" (").append(className(iface.getInterfaceClass())).append(")")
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
        if (usbManager == null) {
            setStatus("USB nao disponivel neste aparelho.");
            return;
        }
        if (currentDevice == null) {
            scanDevices(false);
            if (currentDevice == null) {
                setStatus("Nenhum receptor USB conectado. Plugue a pecinha primeiro.");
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
        try {
            usbManager.requestPermission(currentDevice, pendingIntent);
        } catch (Exception e) {
            setStatus("Erro ao pedir permissao USB.");
            log("Erro requestPermission: " + e.getClass().getSimpleName());
        }
    }

    private synchronized void openAndRead(UsbDevice device) {
        if (reading && connection != null && device != null
                && device.getDeviceName().equals(openedDeviceName)) {
            log("Receptor ja aberto e ouvindo. Toque em \"Aprender tecla\".");
            return;
        }
        stopReading();
        try {
            connection = usbManager == null ? null : usbManager.openDevice(device);
        } catch (Exception e) {
            connection = null;
            log("Erro openDevice: " + e.getClass().getSimpleName());
        }
        if (connection == null) {
            setStatus("Nao foi possivel abrir o receptor USB.");
            log("openDevice retornou nulo (sem permissao ou dispositivo ocupado).");
            return;
        }
        log("Dispositivo aberto com sucesso.");

        // Procura endpoints IN e OUT (bulk ou interrupt) em qualquer interface.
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
        isTiqiaa = device.getVendorId() == 0x10C4 && device.getProductId() == 0x8468;
        openedDeviceName = device.getDeviceName();
        if (isTiqiaa) {
            log("Pecinha Tiqiaa Tview reconhecida (VID 0x10C4 / PID 0x8468). "
                    + "Endpoint OUT: " + (epOut == null ? "NAO encontrado"
                    : "0x" + Integer.toHexString(epOut.getAddress()).toUpperCase(Locale.US)));
        }

        if (chosenEp == null) {
            setStatus("Receptor aberto, mas nenhum endpoint de entrada (IN) foi encontrado.");
            log("Nenhum endpoint IN bulk/interrupt encontrado. Veja a descricao acima.");
            return;
        }

        boolean claimed = false;
        try {
            claimed = connection.claimInterface(chosenIface, true);
        } catch (Exception e) {
            log("Erro claimInterface: " + e.getClass().getSimpleName());
        }
        log("claimInterface(interface " + chosenIface.getId() + ") = " + claimed);

        // Se for CDC (serial), tenta configurar 9600 8N1; ignora se nao for.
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
        synchronized (assembly) { assembly.reset(); }
        if (isTiqiaa) {
            setStatus("Pecinha reconhecida! Fazendo o handshake com ela...");
        } else {
            setStatus("Ouvindo o receptor... Aponte o controle da TV para a pecinha e aperte uma tecla!");
        }
        log("Comecando a ler do endpoint 0x"
                + Integer.toHexString(ep.getAddress()).toUpperCase(Locale.US)
                + " (" + endpointTypeName(ep.getType()) + ").");

        readThread = new Thread(() -> {
            byte[] buffer = new byte[Math.max(64, ep.getMaxPacketSize())];
            while (reading) {
                int n;
                try {
                    n = conn.bulkTransfer(ep, buffer, buffer.length, 1000);
                } catch (Exception e) {
                    log("Erro na leitura USB: " + e.getClass().getSimpleName());
                    break;
                }
                if (n > 0) {
                    log("RECEBIDO " + n + " bytes: " + toHex(buffer, n)
                            + "  | ASCII: " + toAscii(buffer, n));
                    try { handleIncoming(buffer, n); } catch (Exception e) {
                        log("Aviso ao interpretar pacote: " + e.getClass().getSimpleName());
                    }
                } else if (n < 0) {
                    // Timeout normal quando nada chega; continua ouvindo.
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
            log("Leitura encerrada.");
        });
        readThread.setDaemon(true);
        readThread.start();

        if (isTiqiaa && epOut != null) {
            Thread hs = new Thread(this::tiqiaaHandshake);
            hs.setDaemon(true);
            hs.start();
        }
    }

    // ---------- Protocolo Tiqiaa Tview ----------
    // Fontes: XenRE (Habr 2020, traducao em deadboy18/Tiqiaa-USB-IR-Windows),
    // cclairmont/tiqiaa_lirc e deadboy18 (driver Python). Comandos:
    // V=versao, L=idle, S=modo envio, R=modo recepcao, C=cancela recepcao,
    // O=pede captura/saida, D=dados IR, H=desconhecido.
    // Sequencia do ZaZaRemote para receber: V, S, R, C, O -> chegam pacotes D.
    // Tempos IR: bit alto = emissor ligado, 7 bits baixos = ticks de 16 us.

    private void tiqiaaHandshake() {
        try {
            Thread.sleep(250);
            log("Handshake Tiqiaa: pedindo versao (V)...");
            sendTiqiaaCmd('V');
            Thread.sleep(700);
            log("Handshake Tiqiaa: modo envio (S), como o ZaZaRemote faz...");
            sendTiqiaaCmd('S');
            Thread.sleep(700);
            log("Handshake Tiqiaa: modo recepcao (R)...");
            sendTiqiaaCmd('R');
            Thread.sleep(700);
            log("Handshake Tiqiaa: cancelando captura anterior (C)...");
            sendTiqiaaCmd('C');
            Thread.sleep(500);
            setStatus("Pecinha pronta! Toque em \"Aprender tecla\" e aperte a tecla do controle apontando para a pecinha.");
            log("Handshake concluido. Toque em \"Aprender tecla\".");
        } catch (Exception e) {
            log("Aviso no handshake: " + e.getClass().getSimpleName());
        }
    }

    private void learnKey() {
        if (connection == null || !reading) {
            setStatus("Plugue a pecinha USB-C e autorize o USB primeiro.");
            log("Aprender tecla: receptor nao aberto. Plugue a pecinha e toque em Procurar.");
            scanDevices(true);
            return;
        }
        if (!isTiqiaa || epOut == null) {
            setStatus("Ouvindo... Aperte a tecla do controle apontando para a pecinha agora!");
            log("Aprender tecla (modo passivo, dispositivo nao-Tiqiaa). Aperte a tecla agora!");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                log("Aprender tecla: modo recepcao (R)...");
                sendTiqiaaCmd('R');
                Thread.sleep(500);
                log("Aprender tecla: cancelando captura anterior (C)...");
                sendTiqiaaCmd('C');
                Thread.sleep(500);
                log("Aprender tecla: pedindo captura (O)...");
                sendTiqiaaCmd('O');
                setStatus("AGORA! Aperte a tecla do controle apontando para a pecinha, bem pertinho (5 a 10 cm)!");
                log(">>> Aperte a tecla do controle apontando para a pecinha agora! "
                        + "Bem pertinho, mirando na lente. Pode apertar algumas vezes.");
            } catch (Exception e) {
                log("Aviso em Aprender tecla: " + e.getClass().getSimpleName());
            }
        });
        t.setDaemon(true);
        t.start();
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
            frame[0] = 2;                       // report id de saida
            frame[1] = (byte) (fragSize + 3);   // tamanho do fragmento + 3
            frame[2] = (byte) packCounter;      // contador de pacote 1..15
            frame[3] = (byte) fragCount;        // total de fragmentos
            frame[4] = (byte) (i + 1);          // numero do fragmento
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
        int fragCount = buffer[3] & 0xFF;
        int fragIdx = buffer[4] & 0xFF;
        if (fragSize < 0) fragSize = 0;
        if (fragSize > n - 5) fragSize = n - 5;
        byte[] complete = null;
        synchronized (assembly) {
            if (fragIdx <= 1) assembly.reset();
            assembly.write(buffer, 5, fragSize);
            if (fragCount <= 1 || fragIdx >= fragCount) {
                complete = assembly.toByteArray();
                assembly.reset();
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
            case 'D':
                log(">>> CODIGO IR CAPTURADO! (pacote D id=" + id + ", "
                        + payloadLen + " bytes de tempos)");
                decodeIrTimings(pkt, payloadOff, payloadLen);
                setStatus("Tecla capturada! Veja os tempos no log. Toque em Aprender tecla para capturar outra.");
                break;
            case 'S': case 'R': case 'C': case 'L': case 'O': case 'H': {
                int state = payloadLen > 0 ? (pkt[payloadOff] & 0xFF) : -1;
                log("RESPOSTA '" + cmd + "' id=" + id + " estado=" + state
                        + " (3=idle, 9=envio, 19=recepcao)");
                break;
            }
            default:
                log("RESPOSTA desconhecida '" + cmd + "' id=" + id
                        + " payload=" + payloadLen + " bytes");
        }
    }

    private void decodeIrTimings(byte[] pkt, int off, int len) {
        List<Integer> durations = new ArrayList<>();
        List<Boolean> pulses = new ArrayList<>();
        for (int i = off; i < off + len; i++) {
            int b = pkt[i] & 0xFF;
            boolean pulse = (b & 0x80) != 0;
            int us = (b & 0x7F) * 16;
            if (us == 0) continue;
            int last = durations.size() - 1;
            if (last >= 0 && pulses.get(last) == pulse) {
                durations.set(last, durations.get(last) + us);
            } else {
                durations.add(us);
                pulses.add(pulse);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Tempos do sinal (microssegundos, + = pulso, - = pausa):\n");
        for (int i = 0; i < durations.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(pulses.get(i) ? "+" : "-").append(durations.get(i));
        }
        log(sb.toString());
        log("Total: " + durations.size() + " tempos.");
        // Tentativa de leitura NEC: cabecalho ~9000/4500 + 32 bits.
        if (durations.size() >= 66
                && durations.get(0) > 7000 && durations.get(0) < 11000
                && durations.get(1) > 3000 && durations.get(1) < 6000) {
            StringBuilder bits = new StringBuilder();
            for (int i = 0; i < 32; i++) {
                int space = durations.get(3 + i * 2);
                bits.append(space > 1000 ? '1' : '0');
            }
            log("Parece protocolo NEC. Bits (ordem de chegada): " + bits);
        }
    }

    private synchronized void stopReading() {
        reading = false;
        if (readThread != null) {
            readThread.interrupt();
            readThread = null;
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
            }
            connection = null;
        }
        openedDeviceName = null;
    }

    // ---------- Utilidades ----------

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

    private String className(int cls) {
        switch (cls) {
            case UsbConstants.USB_CLASS_AUDIO: return "AUDIO";
            case UsbConstants.USB_CLASS_COMM: return "CDC-COMM";
            case UsbConstants.USB_CLASS_HID: return "HID";
            case UsbConstants.USB_CLASS_MASS_STORAGE: return "MASS-STORAGE";
            case UsbConstants.USB_CLASS_CDC_DATA: return "CDC-DATA";
            case UsbConstants.USB_CLASS_VENDOR_SPEC: return "VENDOR-SPEC";
            case UsbConstants.USB_CLASS_PER_INTERFACE: return "PER-INTERFACE";
            default: return "classe " + cls;
        }
    }
}
