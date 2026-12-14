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
import java.util.HashMap;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String ACTION_USB_PERMISSION =
            "com.leandro.irstudiopro.USB_PERMISSION";

    private UsbManager usbManager;
    private UsbDevice currentDevice;
    private UsbDeviceConnection connection;
    private Thread readThread;
    private volatile boolean reading = false;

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
        log("IR Studio Pro - versao de teste 1.1 (diagnostico do receptor USB)");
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

        // Procura o primeiro endpoint IN (bulk ou interrupt) em qualquer interface.
        UsbInterface chosenIface = null;
        UsbEndpoint chosenEp = null;
        for (int i = 0; i < device.getInterfaceCount() && chosenEp == null; i++) {
            UsbInterface iface = device.getInterface(i);
            for (int e = 0; e < iface.getEndpointCount(); e++) {
                UsbEndpoint ep = iface.getEndpoint(e);
                if (ep.getDirection() == UsbConstants.USB_DIR_IN
                        && (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                        || ep.getType() == UsbConstants.USB_ENDPOINT_XFER_INT)) {
                    chosenIface = iface;
                    chosenEp = ep;
                    break;
                }
            }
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
        setStatus("Ouvindo o receptor... Aponte o controle da TV para a pecinha e aperte uma tecla!");
        log("Comecando a ler do endpoint 0x"
                + Integer.toHexString(ep.getAddress()).toUpperCase(Locale.US)
                + " (" + endpointTypeName(ep.getType()) + "). Aperte uma tecla do controle!");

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
