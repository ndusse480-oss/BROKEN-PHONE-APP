package com.example.phoneremote;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int PORT = 8765;

    private TextView statusText;
    private LinearLayout contentLayout;
    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor();
    private PrintWriter writer;
    private Socket clientSocket;
    private ServerSocket serverSocket;
    private boolean serverRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scrollView = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 40, 40, 40);
        scrollView.addView(root);

        TextView title = new TextView(this);
        title.setText("Phone Remote");
        title.setTextSize(30);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Control the broken phone from your working phone. Both phones must be on the same Wi-Fi or hotspot.");
        subtitle.setTextSize(16);
        subtitle.setPadding(0, 10, 0, 20);
        root.addView(subtitle);

        Button receiverButton = makeButton("Broken Phone - Receiver");
        receiverButton.setOnClickListener(v -> showReceiver());
        root.addView(receiverButton);

        Button controllerButton = makeButton("Working Phone - Controller");
        controllerButton.setOnClickListener(v -> showController());
        root.addView(controllerButton);

        statusText = new TextView(this);
        statusText.setText("Choose one option above.");
        statusText.setTextSize(16);
        statusText.setPadding(0, 20, 0, 20);
        root.addView(statusText);

        contentLayout = new LinearLayout(this);
        contentLayout.setOrientation(LinearLayout.VERTICAL);
        root.addView(contentLayout);

        setContentView(scrollView);
    }

    private Button makeButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(17);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 8, 0, 8);
        button.setLayoutParams(params);
        return button;
    }

    private TextView makeText(String text, float size) {
        TextView textView = new TextView(this);
        textView.setText(text);
        textView.setTextSize(size);
        textView.setPadding(0, 10, 0, 10);
        return textView;
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusText.setText(text));
    }

    private void showReceiver() {
        contentLayout.removeAllViews();
        contentLayout.addView(makeText("On this broken phone:", 20));
        contentLayout.addView(makeText("1. Tap Start Receiver.\n2. Tap Open Accessibility Settings and turn ON Phone Remote.\n3. Note the IP address shown below.\n4. Enter that IP on your working phone.", 16));

        TextView ipText = makeText("IP address: " + getLocalIpAddress(), 20);
        contentLayout.addView(ipText);

        Button startButton = makeButton("Start Receiver");
        startButton.setOnClickListener(v -> {
            ipText.setText("IP address: " + getLocalIpAddress());
            startServer();
        });
        contentLayout.addView(startButton);

        Button accessibilityButton = makeButton("Open Accessibility Settings");
        accessibilityButton.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            startActivity(intent);
        });
        contentLayout.addView(accessibilityButton);

        setStatus("Receiver selected. Tap Start Receiver.");
    }

    private void showController() {
        contentLayout.removeAllViews();
        contentLayout.addView(makeText("Enter broken phone IP address:", 18));

        EditText ipInput = new EditText(this);
        ipInput.setHint("Example: 192.168.1.25");
        ipInput.setTextSize(18);
        ipInput.setSingleLine(true);
        contentLayout.addView(ipInput);

        Button connectButton = makeButton("Connect");
        connectButton.setOnClickListener(v -> connectToReceiver(ipInput.getText().toString().trim()));
        contentLayout.addView(connectButton);

        contentLayout.addView(makeText("Touch pad: tap or swipe here. Look at the broken phone screen while you touch.", 16));

        TouchPadView touchPad = new TouchPadView();
        LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1100);
        padParams.setMargins(0, 10, 0, 10);
        touchPad.setLayoutParams(padParams);
        contentLayout.addView(touchPad);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button backButton = makeButton("Back");
        backButton.setOnClickListener(v -> sendCommand("BACK"));
        Button homeButton = makeButton("Home");
        homeButton.setOnClickListener(v -> sendCommand("HOME"));
        Button recentsButton = makeButton("Recent");
        recentsButton.setOnClickListener(v -> sendCommand("RECENTS"));
        row1.addView(backButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row1.addView(homeButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row1.addView(recentsButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        contentLayout.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        Button swipeUpButton = makeButton("Swipe Up");
        swipeUpButton.setOnClickListener(v -> sendCommand("SWIPE 0.5 0.8 0.5 0.25"));
        Button swipeDownButton = makeButton("Swipe Down");
        swipeDownButton.setOnClickListener(v -> sendCommand("SWIPE 0.5 0.25 0.5 0.8"));
        row2.addView(swipeUpButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row2.addView(swipeDownButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        contentLayout.addView(row2);

        setStatus("Controller selected. Enter IP and tap Connect.");
    }

    private void startServer() {
        if (serverRunning) {
            setStatus("Receiver already running. IP: " + getLocalIpAddress());
            return;
        }
        serverRunning = true;
        new Thread(() -> {
            try {
                serverSocket = new ServerSocket(PORT);
                setStatus("Receiver running. IP: " + getLocalIpAddress() + "\nWaiting for working phone...");
                while (serverRunning) {
                    Socket socket = serverSocket.accept();
                    setStatus("Working phone connected.");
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
                setStatus("Working phone disconnected.");
            } catch (Exception e) {
                setStatus("Connection closed: " + e.getMessage());
            }
        }).start();
    }

    private void handleCommand(String command) {
        RemoteAccessibilityService service = RemoteAccessibilityService.instance;
        if (service == null) {
            setStatus("Accessibility is OFF. Turn ON Phone Remote in Accessibility Settings.");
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
                    service.longPress(Float.parseFloat(parts[1]), Float.parseFloat(parts[2]));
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
            setStatus("Last action: " + command);
        } catch (Exception e) {
            setStatus("Bad command: " + command);
        }
    }

    private void connectToReceiver(String ip) {
        if (ip.isEmpty()) {
            setStatus("Enter the broken phone IP address first.");
            return;
        }
        setStatus("Connecting to " + ip + "...");
        networkExecutor.execute(() -> {
            try {
                if (clientSocket != null) clientSocket.close();
                clientSocket = new Socket(ip, PORT);
                writer = new PrintWriter(clientSocket.getOutputStream(), true);
                setStatus("Connected to broken phone. Now use the touch pad.");
            } catch (Exception e) {
                writer = null;
                setStatus("Connect failed: " + e.getMessage() + "\nCheck same Wi-Fi, IP address, and Start Receiver.");
            }
        });
    }

    private void sendCommand(String command) {
        networkExecutor.execute(() -> {
            if (writer == null) {
                setStatus("Not connected. Enter IP and tap Connect first.");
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
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback()) continue;
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Not found. Connect Wi-Fi or hotspot first.";
    }

    private class TouchPadView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downX;
        private float downY;
        private float currentX = -100;
        private float currentY = -100;
        private long downTime;

        TouchPadView() {
            super(MainActivity.this);
            setBackgroundColor(Color.rgb(30, 30, 30));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setColor(Color.WHITE);
            paint.setTextSize(44);
            canvas.drawText("TOUCH HERE", 40, 70, paint);
            paint.setColor(Color.rgb(0, 200, 255));
            canvas.drawCircle(currentX, currentY, 45, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            currentX = x;
            currentY = y;
            invalidate();

            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                downTime = System.currentTimeMillis();
                return true;
            }

            if (event.getAction() == MotionEvent.ACTION_UP) {
                float startX = clamp(downX / getWidth());
                float startY = clamp(downY / getHeight());
                float endX = clamp(x / getWidth());
                float endY = clamp(y / getHeight());
                double distance = Math.hypot(x - downX, y - downY);
                long duration = System.currentTimeMillis() - downTime;

                if (distance < 30 && duration > 550) {
                    sendCommand("LONG " + startX + " " + startY);
                } else if (distance < 30) {
                    sendCommand("TAP " + startX + " " + startY);
                } else {
                    sendCommand("SWIPE " + startX + " " + startY + " " + endX + " " + endY);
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
    }
}
