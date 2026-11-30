package la.khaopiak.pos;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    static final String APP_URL = "https://sisavanh2016-creator.github.io/PrintTest/pos/";
    static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    static final String ACTION_USB = "la.khaopiak.pos.USB_PERMISSION";

    WebView web;
    final ExecutorService btQueue = Executors.newSingleThreadExecutor();
    final ExecutorService usbQueue = Executors.newSingleThreadExecutor();
    final List<byte[]> pendingUsb = new ArrayList<>();

    final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!ACTION_USB.equals(i.getAction())) return;
            boolean ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            List<byte[]> jobs;
            synchronized (pendingUsb) { jobs = new ArrayList<>(pendingUsb); pendingUsb.clear(); }
            if (!ok) { toast("ເຄື່ອງພິມເຄົາເຕີ: ບໍ່ໄດ້ຮັບອະນຸຍາດ USB"); return; }
            for (byte[] j : jobs) queueUsb(j);
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "PosBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String sc = u.getScheme() == null ? "" : u.getScheme();
                if (sc.equals("http") || sc.equals("https")) return false;
                try {
                    Intent it = sc.equals("intent") ? Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) : new Intent(Intent.ACTION_VIEW, u);
                    startActivity(it);
                } catch (Exception e) {
                    toast("ເປີດບໍ່ໄດ້: " + e.getMessage());
                }
                return true;
            }
        });
        web.setWebChromeClient(new android.webkit.WebChromeClient());

        IntentFilter f = new IntentFilter(ACTION_USB);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(usbReceiver, f);

        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        }
        if (b != null) web.restoreState(b);
        else web.loadUrl(APP_URL);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(usbReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    void toast(String s) {
        runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show());
    }

    // ---------------- JavaScript bridge ----------------
    class Bridge {
        @JavascriptInterface
        public String version() { return "1"; }

        @JavascriptInterface
        public boolean autoKitchen() {
            return getSharedPreferences("pos", MODE_PRIVATE).getBoolean("autoKitchen", true);
        }

        @JavascriptInterface
        public void setAutoKitchen(boolean on) {
            getSharedPreferences("pos", MODE_PRIVATE).edit().putBoolean("autoKitchen", on).apply();
        }

        @JavascriptInterface
        public void printBt(String b64) {
            final byte[] data = Base64.decode(b64, Base64.DEFAULT);
            btQueue.execute(() -> {
                String err = btSend(data);
                if (err != null) {
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                    err = btSend(data);
                }
                if (err != null) toast("ພິມເຂົ້າຄົວບໍ່ໄດ້: " + err);
            });
        }

        @JavascriptInterface
        public void printUsb(String b64) {
            queueUsb(Base64.decode(b64, Base64.DEFAULT));
        }
    }

    // ---------------- Bluetooth (kitchen) ----------------
    BluetoothDevice kitchenPrinter() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) return null;
        Set<BluetoothDevice> set = a.getBondedDevices();
        BluetoothDevice first = null;
        for (BluetoothDevice d : set) {
            String n = d.getName() == null ? "" : d.getName().toUpperCase(Locale.US);
            if (n.contains("MHT") || n.contains("P80")) return d;
            if (first == null && n.contains("PRINT")) first = d;
        }
        return first;
    }

    String btSend(byte[] data) {
        BluetoothSocket s = null;
        try {
            BluetoothDevice d = kitchenPrinter();
            if (d == null) return "ບໍ່ພົບເຄື່ອງພິມ Bluetooth (ເປີດ Bluetooth ແລະ ຈັບຄູ່ MHT-P80H ກ່ອນ)";
            Exception last = null;
            for (int i = 0; i < 3 && s == null; i++) {
                BluetoothSocket t = null;
                try {
                    if (i == 0) t = d.createRfcommSocketToServiceRecord(SPP);
                    else if (i == 1) t = d.createInsecureRfcommSocketToServiceRecord(SPP);
                    else t = (BluetoothSocket) d.getClass().getMethod("createRfcommSocket", int.class).invoke(d, 1);
                    t.connect();
                    s = t;
                } catch (Exception e) {
                    last = e;
                    try { if (t != null) t.close(); } catch (Exception ignored) { }
                }
            }
            if (s == null) return "ເຊື່ອມຕໍ່ບໍ່ໄດ້ (" + (last == null ? "" : last.getMessage()) + ")";
            OutputStream os = s.getOutputStream();
            for (int off = 0; off < data.length; off += 512) {
                os.write(data, off, Math.min(512, data.length - off));
                os.flush();
                Thread.sleep(15);
            }
            Thread.sleep(1500);
            return null;
        } catch (SecurityException e) {
            return "ບໍ່ມີສິດ Bluetooth";
        } catch (Exception e) {
            return e.getMessage();
        } finally {
            try { if (s != null) s.close(); } catch (Exception ignored) { }
        }
    }

    // ---------------- USB (counter) ----------------
    void queueUsb(byte[] data) {
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbDevice dev = null;
        UsbInterface intf = null;
        UsbEndpoint out = null;
        for (int pass = 0; pass < 2 && out == null; pass++) {
            for (UsbDevice d : um.getDeviceList().values()) {
                for (int i = 0; i < d.getInterfaceCount() && out == null; i++) {
                    UsbInterface it = d.getInterface(i);
                    if (pass == 0 && it.getInterfaceClass() != UsbConstants.USB_CLASS_PRINTER) continue;
                    for (int e = 0; e < it.getEndpointCount(); e++) {
                        UsbEndpoint ep = it.getEndpoint(e);
                        if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.getDirection() == UsbConstants.USB_DIR_OUT) {
                            dev = d; intf = it; out = ep; break;
                        }
                    }
                }
                if (out != null) break;
            }
        }
        if (out == null) { toast("ບໍ່ພົບເຄື່ອງພິມເຄົາເຕີ (USB)"); return; }
        if (!um.hasPermission(dev)) {
            synchronized (pendingUsb) { pendingUsb.add(data); }
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent it = new Intent(ACTION_USB).setPackage(getPackageName());
            um.requestPermission(dev, PendingIntent.getBroadcast(this, 0, it, flags));
            return;
        }
        final UsbDevice fd = dev;
        final UsbInterface fi = intf;
        final UsbEndpoint fe = out;
        usbQueue.execute(() -> {
            UsbDeviceConnection c = um.openDevice(fd);
            if (c == null) { toast("ເຄື່ອງພິມເຄົາເຕີ: ເປີດບໍ່ໄດ້"); return; }
            try {
                if (!c.claimInterface(fi, true)) { toast("ເຄື່ອງພິມເຄົາເຕີ: ຖືກໃຊ້ຢູ່"); return; }
                for (int off = 0; off < data.length; off += 4096) {
                    byte[] part = Arrays.copyOfRange(data, off, Math.min(data.length, off + 4096));
                    if (c.bulkTransfer(fe, part, part.length, 8000) < 0) { toast("ເຄື່ອງພິມເຄົາເຕີ: ສົ່ງຂໍ້ມູນບໍ່ສຳເລັດ"); return; }
                }
            } finally {
                try { c.releaseInterface(fi); } catch (Exception ignored) { }
                c.close();
            }
        });
    }
}
