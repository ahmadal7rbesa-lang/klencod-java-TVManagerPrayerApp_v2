package com.klencod.tvmanager;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;

public class MainActivity extends Activity {

    private TextView tvPrayerTimes, tvNextPrayer, tvStatus;
    private EditText etTvIp, etTextToSend;
    private SharedPreferences prefs;

    private final String[] prayerNames = {"الفجر", "الشروق", "الظهر", "العصر", "المغرب", "العشاء"};
    private final int[] prayerMinutesFromMidnight = new int[6];
    private boolean timingsLoaded = false;

    private final Handler countdownHandler = new Handler(Looper.getMainLooper());
    private final Runnable countdownRunnable = new Runnable() {
        @Override
        public void run() {
            updateNextPrayerCountdown();
            countdownHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvPrayerTimes = findViewById(R.id.tvPrayerTimes);
        tvNextPrayer = findViewById(R.id.tvNextPrayer);
        tvStatus = findViewById(R.id.tvStatus);
        etTvIp = findViewById(R.id.etTvIp);
        etTextToSend = findViewById(R.id.etTextToSend);

        Button btnSendText = findViewById(R.id.btnSendText);
        Button btnSendArabic = findViewById(R.id.btnSendArabic);
        Button btnSendEnter = findViewById(R.id.btnSendEnter);
        Button btnBackspace = findViewById(R.id.btnBackspace);
        Button btnBack = findViewById(R.id.btnBack);
        Button btnHome = findViewById(R.id.btnHome);

        prefs = getSharedPreferences("TVPrefs", MODE_PRIVATE);
        etTvIp.setText(prefs.getString("tv_ip", ""));

        fetchPrayerTimes();
        countdownHandler.post(countdownRunnable);

        btnSendText.setOnClickListener(v -> {
            String ip = etTvIp.getText().toString().trim();
            String text = etTextToSend.getText().toString();
            if (ip.isEmpty() || text.isEmpty()) {
                Toast.makeText(this, "أدخل IP التلفزيون والنص أولاً", Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.edit().putString("tv_ip", ip).apply();
            String escapedText = text.replace(" ", "%s");
            sendAdbShellCommand(ip, "input text \"" + escapedText + "\"");
        });

        btnSendArabic.setOnClickListener(v -> {
            String ip = etTvIp.getText().toString().trim();
            String text = etTextToSend.getText().toString();
            if (text.isEmpty()) {
                Toast.makeText(this, "اكتب النص العربي أولاً", Toast.LENGTH_SHORT).show();
                return;
            }

            // نسخ النص إلى الحافظة ليسهل لصقه مباشرة على التلفزيون
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                ClipData clip = ClipData.newPlainText("TV_ARABIC_TEXT", text);
                clipboard.setPrimaryClip(clip);
            }

            if (!ip.isEmpty()) {
                prefs.edit().putString("tv_ip", ip).apply();
                // محاولة الإرسال عبر ADBKeyBoard إن كان مثبتاً على التلفزيون + إرسال Base64 كخيار بديل
                String b64 = Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                String cmd = "am broadcast -a ADB_INPUT_B64 --es msg \"" + b64 + "\"";
                sendAdbShellCommand(ip, cmd);
                tvStatus.setText("الحالة: تم نسخ النص للحافظة ومحاولة إرساله للتلفزيون ✓");
            } else {
                tvStatus.setText("الحالة: تم نسخ النص العربي إلى الحافظة ✓");
            }
        });

        btnSendEnter.setOnClickListener(v -> sendKeyToTv(66, "بحث / موافق"));
        btnBackspace.setOnClickListener(v -> sendKeyToTv(67, "مسح حرف"));
        btnBack.setOnClickListener(v -> sendKeyToTv(4, "رجوع"));
        btnHome.setOnClickListener(v -> sendKeyToTv(3, "الرئيسية"));
    }

    private void sendKeyToTv(int keyCode, String label) {
        String ip = etTvIp.getText().toString().trim();
        if (ip.isEmpty()) {
            Toast.makeText(this, "أدخل IP التلفزيون أولاً", Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.edit().putString("tv_ip", ip).apply();
        sendAdbShellCommand(ip, "input keyevent " + keyCode);
        tvStatus.setText("الحالة: إرسال أمر (" + label + ")...");
    }

    private void fetchPrayerTimes() {
        new Thread(() -> {
            try {
                String apiUrl = "https://api.aladhan.com/v1/timingsByCity?city=Buraydah&country=Saudi%20Arabia&method=4";
                URL url = new URL(apiUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder response = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    response.append(line);
                }
                reader.close();

                JSONObject json = new JSONObject(response.toString());
                JSONObject timings = json.getJSONObject("data").getJSONObject("timings");

                String fajr = cleanTime(timings.getString("Fajr"));
                String sunrise = cleanTime(timings.getString("Sunrise"));
                String dhuhr = cleanTime(timings.getString("Dhuhr"));
                String asr = cleanTime(timings.getString("Asr"));
                String maghrib = cleanTime(timings.getString("Maghrib"));
                String isha = cleanTime(timings.getString("Isha"));

                String[] times = {fajr, sunrise, dhuhr, asr, maghrib, isha};
                for (int i = 0; i < times.length; i++) {
                    prayerMinutesFromMidnight[i] = parseTimeToMinutes(times[i]);
                }
                timingsLoaded = true;

                String formatted = "الفجر: " + fajr + "   |   " +
                                   "الشروق: " + sunrise + "\n" +
                                   "الظهر: " + dhuhr + "   |   " +
                                   "العصر: " + asr + "\n" +
                                   "المغرب: " + maghrib + "   |   " +
                                   "العشاء: " + isha;

                runOnUiThread(() -> {
                    tvPrayerTimes.setText(formatted);
                    updateNextPrayerCountdown();
                });

            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvPrayerTimes.setText("تعذر جلب المواقيت. تأكد من الاتصال بالإنترنت.");
                    tvNextPrayer.setText("الصلاة القادمة: غير متاح حالياً");
                });
            }
        }).start();
    }

    private String cleanTime(String raw) {
        if (raw == null) return "00:00";
        String part = raw.split(" ")[0].trim();
        return part.length() >= 5 ? part.substring(0, 5) : part;
    }

    private int parseTimeToMinutes(String hhmm) {
        try {
            String[] parts = hhmm.split(":");
            int h = Integer.parseInt(parts[0].trim());
            int m = Integer.parseInt(parts[1].trim());
            return h * 60 + m;
        } catch (Exception e) {
            return 0;
        }
    }

    private void updateNextPrayerCountdown() {
        if (!timingsLoaded) return;

        Calendar now = Calendar.getInstance();
        int currentSecondsOfDay = now.get(Calendar.HOUR_OF_DAY) * 3600
                + now.get(Calendar.MINUTE) * 60
                + now.get(Calendar.SECOND);

        int chosenIndex = 0;
        int targetSecondsOfDay;

        boolean foundToday = false;
        for (int i = 0; i < prayerMinutesFromMidnight.length; i++) {
            int pSec = prayerMinutesFromMidnight[i] * 60;
            if (pSec > currentSecondsOfDay) {
                chosenIndex = i;
                targetSecondsOfDay = pSec;
                int diff = targetSecondsOfDay - currentSecondsOfDay;
                tvNextPrayer.setText("الصلاة القادمة: " + prayerNames[chosenIndex] + " — متبقي " + formatDuration(diff));
                foundToday = true;
                break;
            }
        }

        if (!foundToday) {
            // بعد العشاء، الصلاة القادمة هي الفجر لليوم التالي
            int diffToFajrTomorrow = (24 * 3600 - currentSecondsOfDay) + (prayerMinutesFromMidnight[0] * 60);
            tvNextPrayer.setText("الصلاة القادمة: الفجر — متبقي " + formatDuration(diffToFajrTomorrow));
        }
    }

    private String formatDuration(int totalSeconds) {
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;
        return String.format("%02d:%02d:%02d", hours, minutes, seconds);
    }

    private void sendAdbShellCommand(String ip, String shellCommand) {
        runOnUiThread(() -> tvStatus.setText("الحالة: جاري الإرسال إلى " + ip + "..."));
        new Thread(() -> {
            try (Socket socket = new Socket(ip, 5555)) {
                socket.setSoTimeout(4000);
                OutputStream out = socket.getOutputStream();

                byte[] banner = "host::\0".getBytes(StandardCharsets.UTF_8);
                out.write(buildAdbPacket(0x4e584e43, 0x01000000, 4096, banner));
                out.flush();
                Thread.sleep(200);

                byte[] cmdBytes = ("shell:" + shellCommand + "\0").getBytes(StandardCharsets.UTF_8);
                out.write(buildAdbPacket(0x4e45504f, 1, 0, cmdBytes));
                out.flush();
                Thread.sleep(300);

                runOnUiThread(() -> tvStatus.setText("الحالة: تم الإرسال بنجاح ✓"));
            } catch (Exception e) {
                runOnUiThread(() -> tvStatus.setText("خطأ في الاتصال: تأكد من تفعيل تصحيح USB على التلفزيون"));
            }
        }).start();
    }

    private byte[] buildAdbPacket(int command, int arg0, int arg1, byte[] data) {
        int checksum = 0;
        for (byte b : data) {
            checksum += (b & 0xFF);
        }
        ByteBuffer buffer = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(command);
        buffer.putInt(arg0);
        buffer.putInt(arg1);
        buffer.putInt(data.length);
        buffer.putInt(checksum);
        buffer.putInt(command ^ 0xFFFFFFFF);
        buffer.put(data);
        return buffer.array();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        countdownHandler.removeCallbacks(countdownRunnable);
    }
}