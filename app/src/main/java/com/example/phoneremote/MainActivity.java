package com.example.phoneremote;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int PORT = 8765;
    private static final int DISCOVERY_PORT = 8767;
    private static final String DISCOVERY_MAGIC = "PHONE_REMOTE_HOST";
    private static final int REQUEST_MEDIA_PROJECTION = 1001;

    private ScrollView mainScroll;
    private TextView statusText;
    private LinearLayout contentLayout;
    private ImageView screenView;
    private EditText ipInput;
    private Bitmap lastBitmap;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor();
    private PrintWriter writer;
    private Socket clientSocket;
    private Socket screenSocket;
    private ServerSocket serverSocket;
    private volatile boolean serverRunning = false;
    private volatile boolean screenReceiving = false;
    private volatile boolean discovering = false;
    private volatile boolean broadcasting = false;

    private float touchDownX;
    private float touchDownY;
    private long touchDownTime;
    private boolean longPressTriggered = false;
    private Runnable longPressRunnable;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mainScroll = findViewById(R.id.mainScroll);
        statusText = findViewById(R.id.statusText);
        contentLayout = findViewById(R.id.contentLayout);

        Button receiverButton = findViewById(R.id.receiverButton);
        receiverButton.setOnClickListener(v -> showReceiver());

        Button controllerButton = findViewById(R.id.controllerButton);
        controllerButton.setOnClickListener(v -> showController());
    }

    private Button makeStyledButton(String text, int bgResId) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setBackgroundResource(bgResId);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 120);
        params.setMargins(4, 6, 4, 6);
        button.setLayoutParams(params);
        return button;
    }

    private TextView makeText(String text, float size, int colorHex, boolean bold) {
        TextView textView = new TextView(this);
        textView.setText(text);
        textView.setTextSize(size);
        textView.setTextColor(colorHex);
        if (bold) textView.setTypeface(null, android.graphics.Typeface.BOLD);
        textView.setPadding(0, 6, 0, 6);
        return textView;
    }

    private void setStatus(String text) {
        uiHandler.post(() -> statusText.setText(text));
    }

    // ==================== RECEIVER (BROKEN PHONE) ====================
    private void showReceiver() {
        discovering = false;
        contentLayout.removeAllViews();
        contentLayout.addView(makeText("Broken Phone Setup", 18, Color.parseColor("#0F172A"), true));
        contentLayout.addView(makeText(
                "1. Tap Start Receiver (auto-visible on Wi-Fi)\n"
                + "2. Tap Start Screen Sharing & allow\n"
                + "3. Turn ON Phone Remote in Accessibility",
                13, Color.parseColor("#475569"), false));

        String accessState = RemoteAccessibilityService.instance != null ? "ON" : "OFF";
        contentLayout.addView(makeText("Accessibility Status: " + accessState, 14,
                RemoteAccessibilityService.instance != null ? Color.parseColor("#0D9488") : Color.parseColor("#DC2626"), true));

        TextView ipText = makeText("IP: " + getLocalIpAddress(), 16, Color.parseColor("#2563EB"), true);
        contentLayout.addView(ipText);

        Button startButton = makeStyledButton("Start Receiver + Auto-Discover", R.drawable.bg_btn_primary);
        startButton.setOnClickListener(v -> {
            ipText.setText("IP: " + getLocalIpAddress());
            startServer();
            startDiscoveryBroadcast();
        });
        contentLayout.addView(startButton);

        Button screenButton = makeStyledButton("Start Screen Sharing", R.drawable.bg_btn_teal);
        screenButton.setOnClickListener(v -> startScreenSharing());
        contentLayout.addView(screenButton);

        Button accessibilityButton = makeStyledButton("Open Accessibility Settings", R.drawable.bg_btn_dark);
        accessibilityButton.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        contentLayout.addView(accessibilityButton);

        setStatus("Receiver mode ready. Tap Start Receiver.");
    }

    private void startDiscoveryBroadcast() {
        if (broadcasting) return;
        broadcasting = true;
        new Thread(() -> {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                socket.setBroadcast(true);
                while (broadcasting && serverRunning) {
                    String myIp = getLocalIpAddress();
                    if (myIp != null && myIp.contains(".")) {
                        String payload = DISCOVERY_MAGIC + ":" + myIp + ":" + Build.MODEL;
                        byte[] data = payload.getBytes("UTF-8");
                        // Send to global broadcast
                        try {
                            socket.send(new DatagramPacket(data, data.length,
                                    InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT));
                        } catch (Exception ignored) {}
                        // Send to subnet broadcast (helps on mobile hotspots)
                        String[] parts = myIp.split("\\.");
                        if (parts.length == 4) {
                            String subnetBcast = parts[0] + "." + parts[1] + "." + parts[2] + ".255";
                            try {
                                socket.send(new DatagramPacket(data, data.length,
                                        InetAddress.getByName(subnetBcast), DISCOVERY_PORT));
                            } catch (Exception ignored) {}
                        }
                    }
                    Thread.sleep(1500);
                }
            } catch (Exception ignored) {
            } finally {
                broadcasting = false;
                if (socket != null) socket.close();
            }
        }).start();
    }

    private void startScreenSharing() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2001);
        }
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            setStatus("Screen sharing is not available on this phone.");
            return;
        }
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent serviceIntent = new Intent(this, ScreenCaptureService.class);
                serviceIntent.putExtra("resultCode", resultCode);
                serviceIntent.putExtra("data", data);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
                setStatus("Fast screen sharing started.");
            } else {
                setStatus("Screen sharing permission denied.");
            }
        }
    }

    // ==================== CONTROLLER (WORKING PHONE) ====================
    private void showController() {
        broadcasting = false;
        contentLayout.removeAllViews();
        contentLayout.addView(makeText("Controller", 18, Color.parseColor("#0F172A"), true));

        Button autoFindBtn = makeStyledButton("Auto-Detect Broken Phone on Wi-Fi", R.drawable.bg_btn_primary);
        autoFindBtn.setOnClickListener(v -> startAutoDiscovery());
        contentLayout.addView(autoFindBtn);

        ipInput = new EditText(this);
        ipInput.setHint("Or enter IP manually (e.g. 192.168.1.25)");
        ipInput.setTextSize(14);
        ipInput.setSingleLine(true);
        ipInput.setPadding(28, 22, 28, 22);
        ipInput.setBackgroundResource(R.drawable.bg_input);
        LinearLayout.LayoutParams ipParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ipParams.setMargins(4, 6, 4, 6);
        ipInput.setLayoutParams(ipParams);
        contentLayout.addView(ipInput);

        Button connectButton = makeStyledButton("Connect", R.drawable.bg_btn_teal);
        connectButton.setOnClickListener(v -> connectToReceiver(ipInput.getText().toString().trim()));
        contentLayout.addView(connectButton);

        screenView = new ImageView(this);
        screenView.setBackgroundResource(R.drawable.bg_screen_frame);
        screenView.setScaleType(ImageView.ScaleType.FIT_XY);
        LinearLayout.LayoutParams screenParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1080);
        screenParams.setMargins(0, 12, 0, 12);
        screenView.setLayoutParams(screenParams);
        screenView.setOnTouchListener((view, event) -> handleScreenTouch(event));
        contentLayout.addView(screenView);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER);
        Button backButton = makeStyledButton("Back", R.drawable.bg_btn_dark);
        backButton.setOnClickListener(v -> sendCommand("BACK"));
        Button homeButton = makeStyledButton("Home", R.drawable.bg_btn_dark);
        homeButton.setOnClickListener(v -> sendCommand("HOME"));
        Button recentsButton = makeStyledButton("Recent", R.drawable.bg_btn_dark);
        recentsButton.setOnClickListener(v -> sendCommand("RECENTS"));
        row1.addView(backButton, new LinearLayout.LayoutParams(0, 115, 1));
        row1.addView(homeButton, new LinearLayout.LayoutParams(0, 115, 1));
        row1.addView(recentsButton, new LinearLayout.LayoutParams(0, 115, 1));
        contentLayout.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button swipeUpButton = makeStyledButton("Swipe Up", R.drawable.bg_btn_primary);
        swipeUpButton.setOnClickListener(v -> sendCommand("SWIPE 0.5 0.8 0.5 0.25"));
        Button swipeDownButton = makeStyledButton("Swipe Down", R.drawable.bg_btn_primary);
        swipeDownButton.setOnClickListener(v -> sendCommand("SWIPE 0.5 0.25 0.5 0.8"));
        row2.addView(swipeUpButton, new LinearLayout.LayoutParams(0, 115, 1));
        row2.addView(swipeDownButton, new LinearLayout.LayoutParams(0, 115, 1));
        contentLayout.addView(row2);

        setStatus("Scanning Wi-Fi for broken phone...");
        startAutoDiscovery();
    }

    private void startAutoDiscovery() {
        if (discovering) return;
        discovering = true;
        setStatus("Listening for broken phone on same Wi-Fi/hotspot...");
        new Thread(() -> {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket(null);
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(DISCOVERY_PORT));
                socket.setSoTimeout(2500);
                byte[] buf = new byte[512];
                while (discovering) {
                    try {
                        DatagramPacket packet = new DatagramPacket(buf, buf.length);
                        socket.receive(packet);
                        String msg = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                        if (msg.startsWith(DISCOVERY_MAGIC + ":")) {
                            String[] parts = msg.split(":", 3);
                            String foundIp = parts.length >= 2 ? parts[1] : packet.getAddress().getHostAddress();
                            String model = parts.length >= 3 ? parts[2] : "Broken Phone";
                            discovering = false;
                            uiHandler.post(() -> {
                                if (ipInput != null) ipInput.setText(foundIp);
                                setStatus("Found " + model + " (" + foundIp + ")! Connecting...");
                                connectToReceiver(foundIp);
                            });
                            break;
                        }
                    } catch (java.net.SocketTimeoutException ignored) {
                    }
                }
            } catch (Exception e) {
                setStatus("Auto-detect unavailable: " + e.getMessage());
            } finally {
                discovering = false;
                if (socket != null) socket.close();
            }
        }).start();
    }

    // ==================== TOUCH & REAL PRESS-AND-HOLD ====================
    private boolean handleScreenTouch(MotionEvent event) {
        if (screenView == null || screenView.getWidth() == 0 || screenView.getHeight() == 0) {
            return true;
        }
        float x = event.getX();
        float y = event.getY();
        int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            if (mainScroll != null) mainScroll.requestDisallowInterceptTouchEvent(true);
            touchDownX = x;
            touchDownY = y;
            touchDownTime = System.currentTimeMillis();
            longPressTriggered = false;

            float sx = clamp(touchDownX / screenView.getWidth());
            float sy = clamp(touchDownY / screenView.getHeight());
            longPressRunnable = () -> {
                longPressTriggered = true;
                sendCommand("LONG " + sx + " " + sy + " 750");
                setStatus("Sent press-and-hold");
            };
            uiHandler.postDelayed(longPressRunnable, 520);
            return true;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            double dist = Math.hypot(x - touchDownX, y - touchDownY);
            if (dist > 35 && longPressRunnable != null) {
                uiHandler.removeCallbacks(longPressRunnable);
                longPressRunnable = null;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (mainScroll != null) mainScroll.requestDisallowInterceptTouchEvent(false);
            if (longPressRunnable != null) {
                uiHandler.removeCallbacks(longPressRunnable);
                longPressRunnable = null;
            }
            if (action == MotionEvent.ACTION_UP && !longPressTriggered) {
                float startX = clamp(touchDownX / screenView.getWidth());
                float startY = clamp(touchDownY / screenView.getHeight());
                float endX = clamp(x / screenView.getWidth());
                float endY = clamp(y / screenView.getHeight());
                double distance = Math.hypot(x - touchDownX, y - touchDownY);
                if (distance < 35) {
                    sendCommand("TAP " + startX + " " + startY);
                } else {
                    sendCommand("SWIPE " + startX + " " + startY + " " + endX + " " + endY);
                }
            }
            return true;
        }
        return true;
    }

    private float clamp(float value) {
        if (value < 0f) return 0f;
        if (value > 1f) return 1f;
        return value;
    }

    // ==================== COMMAND SERVER ====================
    private void startServer() {
        if (serverRunning) {
            setStatus("Receiver already running. IP: " + getLocalIpAddress());
            return;
        }
        serverRunning = true;
        new Thread(() -> {
            try {
                serverSocket = new ServerSocket();
                serverSocket.setReuseAddress(true);
                serverSocket.bind(new InetSocketAddress(PORT));
                setStatus("Receiver running & broadcasting. IP: " + getLocalIpAddress());
                while (serverRunning) {
                    Socket socket = serverSocket.accept();
                    socket.setTcpNoDelay(true);
                    setStatus("Controller connected.");
                    handleClient(socket);
                }
            } catch (Exception e) {
                serverRunning = false;
                setStatus("Receiver error: " + e.getMessage());
            }
        }).start();
    }

    private void handleClient(Socket socket) {
        new Thread(() -> {
            try {
                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                String line;
                while ((line = reader.readLine()) != null) {
                    handleCommand(line.trim());
                }
                setStatus("Controller disconnected.");
            } catch (Exception e) {
                setStatus("Connection closed: " + e.getMessage());
            }
        }).start();
    }

    private void handleCommand(String command) {
        RemoteAccessibilityService service = RemoteAccessibilityService.instance;
        if (service == null) {
            setStatus("Accessibility is OFF. Enable Phone Remote in Settings.");
            return;
        }
        try {
            String[] parts = command.split(" ");
            if (parts.length == 0) return;
            switch (parts[0]) {
                case "TAP":
                    service.tap(Float.parseFloat(parts[1]), Float.parseFloat(parts[2]));
                    break;
                case "LONG":
                    long dur = parts.length >= 4 ? Long.parseLong(parts[3]) : 750L;
                    service.longPress(Float.parseFloat(parts[1]), Float.parseFloat(parts[2]), dur);
                    break;
                case "SWIPE":
                    service.swipe(
                            Float.parseFloat(parts[1]),
                            Float.parseFloat(parts[2]),
                            Float.parseFloat(parts[3]),
                            Float.parseFloat(parts[4]));
                    break;
                case "BACK":
                    service.back();
                    break;
                case "HOME":
                    service.home();
                    break;
                case "RECENTS":
                    service.recents();
                    break;
            }
            setStatus("Last: " + command + " | " + RemoteAccessibilityService.lastGestureStatus);
        } catch (Exception e) {
            setStatus("Bad command: " + command);
        }
    }

    // ==================== CONNECT & MIRROR ====================
    private void connectToReceiver(String ip) {
        if (ip.isEmpty()) {
            setStatus("Enter IP or tap Auto-Detect.");
            return;
        }
        discovering = false;
        screenReceiving = false;
        try { if (screenSocket != null) screenSocket.close(); } catch (Exception ignored) {}
        setStatus("Connecting to " + ip + "...");
        startScreenReceiver(ip);
        networkExecutor.execute(() -> {
            try {
                if (clientSocket != null) clientSocket.close();
                clientSocket = new Socket();
                clientSocket.setTcpNoDelay(true);
                clientSocket.connect(new InetSocketAddress(ip, PORT), 4000);
                writer = new PrintWriter(clientSocket.getOutputStream(), true);
                setStatus("Connected to " + ip + ". Waiting for screen...");
            } catch (Exception e) {
                writer = null;
                setStatus("Connect failed: " + e.getMessage());
            }
        });
    }

    private void startScreenReceiver(String ip) {
        screenReceiving = true;
        new Thread(() -> {
            Socket socket = null;
            for (int attempt = 0; attempt < 25 && socket == null && screenReceiving; attempt++) {
                try {
                    socket = new Socket();
                    socket.setTcpNoDelay(true);
                    socket.connect(new InetSocketAddress(ip, ScreenCaptureService.SCREEN_PORT), 2500);
                } catch (Exception e) {
                    socket = null;
                    setStatus("Waiting for Screen Sharing on broken phone...");
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                }
            }
            if (socket == null) {
                screenReceiving = false;
                setStatus("No screen stream. Start Screen Sharing on broken phone.");
                return;
            }
            screenSocket = socket;
            try {
                DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 32768));
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                setStatus("Live mirror connected (Fast Mode).");
                while (screenReceiving) {
                    int length = input.readInt();
                    if (length <= 0 || length > 5000000) break;
                    byte[] frame = new byte[length];
                    input.readFully(frame);
                    Bitmap bitmap = BitmapFactory.decodeByteArray(frame, 0, frame.length, opts);
                    if (bitmap != null && screenView != null) {
                        uiHandler.post(() -> {
                            Bitmap old = lastBitmap;
                            lastBitmap = bitmap;
                            screenView.setImageBitmap(bitmap);
                            if (old != null && !old.isRecycled()) old.recycle();
                        });
                    }
                }
            } catch (Exception e) {
                setStatus("Screen disconnected: " + e.getMessage());
            } finally {
                screenReceiving = false;
                try { socket.close(); } catch (Exception ignored) {}
            }
        }).start();
    }

    private void sendCommand(String command) {
        networkExecutor.execute(() -> {
            if (writer == null) {
                setStatus("Not connected yet.");
                return;
            }
            writer.println(command);
            setStatus("Sent: " + command);
        });
    }

    private String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Not found (connect Wi-Fi/hotspot)";
    }

    @Override
    protected void onDestroy() {
        discovering = false;
        broadcasting = false;
        screenReceiving = false;
        super.onDestroy();
    }
}
