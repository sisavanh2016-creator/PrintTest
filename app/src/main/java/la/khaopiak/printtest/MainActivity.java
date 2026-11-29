package la.khaopiak.printtest;

import android.Manifest;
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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {

    static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    static final String ACTION_USB = "la.khaopiak.printtest.USB_PERMISSION";
    static final int WIDTH = 576; // 80 mm printer, 203 dpi

    static final String[] CUT_NAMES = {
            "A: GS V 0", "B: GS V 1", "C: GS V 66 0", "D: ESC i", "E: ESC m", "ບໍ່ຕັດ"};
    static final byte[][] CUTS = {
            {0x1D, 0x56, 0x00},
            {0x1D, 0x56, 0x01},
            {0x1D, 0x56, 0x42, 0x00},
            {0x1B, 0x69},
            {0x1B, 0x6D},
            {}};

    TextView log;
    Spinner btSpinner, cutSpinner;
    final List<BluetoothDevice> btDevices = new ArrayList<>();
    byte[] pendingUsb;

    final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!ACTION_USB.equals(i.getAction())) return;
            boolean ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            if (ok && pendingUsb != null) {
                byte[] d = pendingUsb;
                pendingUsb = null;
                usbPrint(d);
            } else {
                say("USB: ບໍ່ໄດ້ຮັບອະນຸຍາດ");
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        sv.addView(root);
        setContentView(sv);

        root.addView(label("ທົດສອບພິມ (ເຂົ້າປຽກປູ-ປາ ສາຂາ 5)", 26, true));

        root.addView(label("1) ເຄື່ອງພິມຄົວ (Bluetooth)", 22, true));
        btSpinner = new Spinner(this);
        root.addView(btSpinner);
        root.addView(button("ໂຫຼດລາຍຊື່ Bluetooth ທີ່ຈັບຄູ່ແລ້ວ", this::loadBt));
        root.addView(label("ຄຳສັ່ງຕັດເຈ້ຍ:", 18, false));
        cutSpinner = new Spinner(this);
        cutSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, CUT_NAMES));
        root.addView(cutSpinner);
        root.addView(button("ທົດສອບພິມ ໃບສັ່ງເຄື່ອງຄົວ", () -> btPrint(kitchenJob())));
        root.addView(button("ທົດສອບຕັດເຈ້ຍທຸກແບບ (A–E)", () -> btPrint(cutTestJob())));

        root.addView(label("2) ເຄື່ອງພິມເຄົາເຕີ (USB)", 22, true));
        root.addView(button("ທົດສອບພິມ ໃບບິນເຄົາເຕີ", () -> usbPrint(counterJob())));
        root.addView(button("ເບິ່ງອຸປະກອນ USB", this::listUsb));

        root.addView(label("ບັນທຶກ:", 18, true));
        log = label("", 16, false);
        root.addView(log);

        IntentFilter f = new IntentFilter(ACTION_USB);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(usbReceiver, f);

        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        } else {
            loadBt();
        }
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(usbReceiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        loadBt();
    }

    // ---------- UI helpers ----------
    TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.BLACK);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, 16, 0, 8);
        return t;
    }

    Button button(String s, Runnable r) {
        Button bt = new Button(this);
        bt.setText(s);
        bt.setTextSize(20);
        bt.setAllCaps(false);
        bt.setOnClickListener(v -> r.run());
        bt.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bt;
    }

    void say(String s) {
        runOnUiThread(() -> {
            String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            log.setText(t + "  " + s + "\n" + log.getText());
        });
    }

    // ---------- Bluetooth ----------
    void loadBt() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) { say("ເຄື່ອງນີ້ບໍ່ມີ Bluetooth"); return; }
            if (!a.isEnabled()) { say("ກະລຸນາເປີດ Bluetooth ກ່ອນ"); return; }
            Set<BluetoothDevice> set = a.getBondedDevices();
            btDevices.clear();
            List<String> names = new ArrayList<>();
            int pick = 0;
            for (BluetoothDevice d : set) {
                String n = d.getName() == null ? "(ບໍ່ມີຊື່)" : d.getName();
                String up = n.toUpperCase(Locale.US);
                if (up.contains("MHT") || up.contains("P80") || up.contains("PRINT")) pick = btDevices.size();
                btDevices.add(d);
                names.add(n + "  [" + d.getAddress() + "]");
            }
            btSpinner.setAdapter(new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_dropdown_item, names));
            if (!names.isEmpty()) btSpinner.setSelection(pick);
            say("Bluetooth: ພົບ " + names.size() + " ເຄື່ອງທີ່ຈັບຄູ່ແລ້ວ");
        } catch (SecurityException e) {
            say("Bluetooth: ບໍ່ມີສິດ (" + e.getMessage() + ")");
        }
    }

    void btPrint(byte[] data) {
        int idx = btSpinner.getSelectedItemPosition();
        if (idx < 0 || idx >= btDevices.size()) { say("ຍັງບໍ່ໄດ້ເລືອກເຄື່ອງພິມ Bluetooth"); return; }
        BluetoothDevice d = btDevices.get(idx);
        say("Bluetooth: ກຳລັງເຊື່ອມຕໍ່...");
        new Thread(() -> {
            BluetoothSocket s = null;
            Exception last = null;
            for (int i = 0; i < 3 && s == null; i++) {
                BluetoothSocket t = null;
                try {
                    if (i == 0) t = d.createRfcommSocketToServiceRecord(SPP);
                    else if (i == 1) t = d.createInsecureRfcommSocketToServiceRecord(SPP);
                    else t = (BluetoothSocket) d.getClass()
                                .getMethod("createRfcommSocket", int.class).invoke(d, 1);
                    t.connect();
                    s = t;
                } catch (Exception e) {
                    last = e;
                    try { if (t != null) t.close(); } catch (Exception ignored) { }
                }
            }
            if (s == null) {
                say("Bluetooth: ເຊື່ອມຕໍ່ບໍ່ໄດ້ — " + (last == null ? "" : last.getMessage())
                        + " (ເຄື່ອງພິມອາດກຳລັງເຊື່ອມກັບເຄື່ອງອື່ນຢູ່)");
                return;
            }
            try {
                OutputStream os = s.getOutputStream();
                for (int off = 0; off < data.length; off += 512) {
                    os.write(data, off, Math.min(512, data.length - off));
                    os.flush();
                    Thread.sleep(15);
                }
                Thread.sleep(1500);
                say("Bluetooth: ສົ່ງແລ້ວ " + data.length + " bytes ✓");
            } catch (Exception e) {
                say("Bluetooth: ສົ່ງຂໍ້ມູນບໍ່ສຳເລັດ — " + e.getMessage());
            } finally {
                try { s.close(); } catch (Exception ignored) { }
            }
        }).start();
    }

    // ---------- USB ----------
    void listUsb() {
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        if (um.getDeviceList().isEmpty()) { say("USB: ບໍ່ພົບອຸປະກອນ"); return; }
        for (UsbDevice d : um.getDeviceList().values()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.getInterfaceCount(); i++) sb.append(d.getInterface(i).getInterfaceClass()).append(' ');
            say("USB: " + d.getDeviceName() + " VID=" + d.getVendorId() + " PID=" + d.getProductId()
                    + " class=" + sb.toString().trim() + (um.hasPermission(d) ? " (ມີສິດ)" : ""));
        }
    }

    void usbPrint(byte[] data) {
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbDevice dev = null;
        UsbInterface intf = null;
        UsbEndpoint out = null;
        // prefer USB printer class (7), otherwise any interface with a bulk OUT endpoint
        for (int pass = 0; pass < 2 && out == null; pass++) {
            for (UsbDevice d : um.getDeviceList().values()) {
                for (int i = 0; i < d.getInterfaceCount() && out == null; i++) {
                    UsbInterface it = d.getInterface(i);
                    if (pass == 0 && it.getInterfaceClass() != UsbConstants.USB_CLASS_PRINTER) continue;
                    for (int e = 0; e < it.getEndpointCount(); e++) {
                        UsbEndpoint ep = it.getEndpoint(e);
                        if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                                && ep.getDirection() == UsbConstants.USB_DIR_OUT) {
                            dev = d; intf = it; out = ep; break;
                        }
                    }
                }
                if (out != null) break;
            }
        }
        if (out == null) { say("USB: ບໍ່ພົບເຄື່ອງພິມ USB"); return; }
        if (!um.hasPermission(dev)) {
            pendingUsb = data;
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent it = new Intent(ACTION_USB).setPackage(getPackageName());
            um.requestPermission(dev, PendingIntent.getBroadcast(this, 0, it, flags));
            say("USB: ກະລຸນາກົດ ອະນຸຍາດ (OK) ໃນໜ້າຈໍ");
            return;
        }
        final UsbDevice fd = dev;
        final UsbInterface fi = intf;
        final UsbEndpoint fe = out;
        new Thread(() -> {
            UsbDeviceConnection c = um.openDevice(fd);
            if (c == null) { say("USB: ເປີດອຸປະກອນບໍ່ໄດ້"); return; }
            try {
                if (!c.claimInterface(fi, true)) { say("USB: claimInterface ບໍ່ໄດ້"); return; }
                int chunk = 4096;
                for (int off = 0; off < data.length; off += chunk) {
                    byte[] part = Arrays.copyOfRange(data, off, Math.min(data.length, off + chunk));
                    int n = c.bulkTransfer(fe, part, part.length, 5000);
                    if (n < 0) { say("USB: ສົ່ງບໍ່ສຳເລັດ (bulkTransfer=" + n + ")"); return; }
                }
                say("USB: ສົ່ງແລ້ວ " + data.length + " bytes ✓");
            } finally {
                try { c.releaseInterface(fi); } catch (Exception ignored) { }
                c.close();
            }
        }).start();
    }

    // ---------- Print jobs ----------
    String now() {
        return new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(new Date());
    }

    byte[] kitchenJob() {
        int cut = Math.max(0, cutSpinner.getSelectedItemPosition());
        Bitmap bm = render(new String[]{
                "#ທົດສອບ ໃບສັ່ງເຄື່ອງຄົວ",
                "ໂຕະ 5",
                now(),
                "--------------------------------",
                "ເຂົ້າປຽກປູ  x2",
                "ໝີ່ເຫຼືອງທະເລ  x1",
                "ເພີ່ມປູ  x1",
                "--------------------------------",
                "ຄຳສັ່ງຕັດ: " + CUT_NAMES[cut]});
        return job(bm, CUTS[cut]);
    }

    byte[] cutTestJob() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < 5; i++) {
            Bitmap bm = render(new String[]{"#ແບບ " + CUT_NAMES[i], "ຖ້າເຈ້ຍຖືກຕັດລຸ່ມນີ້ = ແບບນີ້ໃຊ້ໄດ້"});
            byte[] j = job(bm, CUTS[i]);
            o.write(j, 0, j.length);
        }
        return o.toByteArray();
    }

    byte[] counterJob() {
        Bitmap bm = render(new String[]{
                "#ທົດສອບ ໃບບິນເຄົາເຕີ",
                "ຮ້ານເຂົ້າປຽກປູ-ປາ ສາຂາ 5 ວັດໄຕ",
                now(),
                "--------------------------------",
                "ເຂົ້າປຽກປູ x1        69,000",
                "ນ້ຳທິບ (ກາງ) x1      10,000",
                "--------------------------------",
                "#ລວມ  79,000 ກີບ"});
        return job(bm, CUTS[1]);
    }

    /** Lines starting with '#' are printed large and bold. */
    Bitmap render(String[] lines) {
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(Color.BLACK);
        small.setTextSize(30);
        Paint big = new Paint(small);
        big.setTextSize(42);
        big.setTypeface(Typeface.DEFAULT_BOLD);
        int h = 20;
        for (String l : lines) h += l.startsWith("#") ? 64 : 46;
        h += 20;
        Bitmap bm = Bitmap.createBitmap(WIDTH, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        c.drawColor(Color.WHITE);
        int y = 20;
        for (String l : lines) {
            boolean b = l.startsWith("#");
            Paint p = b ? big : small;
            y += b ? 64 : 46;
            c.drawText(b ? l.substring(1) : l, 8, y - 14, p);
        }
        return bm;
    }

    /** ESC @, raster image (GS v 0 in 24-row bands), feed 5 lines, cut. */
    byte[] job(Bitmap bm, byte[] cut) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0x1B); o.write(0x40);
        int w = bm.getWidth(), h = bm.getHeight(), wb = (w + 7) / 8;
        int[] px = new int[w * h];
        bm.getPixels(px, 0, w, 0, 0, w, h);
        for (int y0 = 0; y0 < h; y0 += 24) {
            int rows = Math.min(24, h - y0);
            o.write(0x1D); o.write(0x76); o.write(0x30); o.write(0x00);
            o.write(wb & 0xFF); o.write((wb >> 8) & 0xFF);
            o.write(rows & 0xFF); o.write((rows >> 8) & 0xFF);
            for (int y = y0; y < y0 + rows; y++) {
                for (int xb = 0; xb < wb; xb++) {
                    int v = 0;
                    for (int bit = 0; bit < 8; bit++) {
                        int x = xb * 8 + bit;
                        if (x < w) {
                            int c = px[y * w + x];
                            int lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000;
                            if (lum < 128) v |= 0x80 >> bit;
                        }
                    }
                    o.write(v);
                }
            }
        }
        o.write(0x1B); o.write(0x64); o.write(0x05);
        o.write(cut, 0, cut.length);
        return o.toByteArray();
    }
}
