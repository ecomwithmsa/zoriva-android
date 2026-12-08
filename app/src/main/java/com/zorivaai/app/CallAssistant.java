package com.zorivaai.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.ContactsContract;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.Locale;

/**
 * ZORIVA call assistant (runs only while the owner has switched it on; a notification always shows it is on).
 * When the phone rings it says who is calling, listens once for "answer" or "decline" in the owner's language,
 * and answers or declines the call. Buttons on the notification do the same. After a decline it offers a ready
 * text message to the caller, which the owner opens and sends themselves.
 */
public class CallAssistant extends Service {
    static final String ACTION_ANSWER = "com.zorivaai.app.ANSWER", ACTION_DECLINE = "com.zorivaai.app.DECLINE", ACTION_STOP = "com.zorivaai.app.STOP";
    private static final String CH_ON = "zv_on", CH_CALL = "zv_call";
    private static final int N_ON = 7, N_CALL = 8, N_MSG = 9;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsOk;
    private SpeechRecognizer sr;
    private BroadcastReceiver rx;
    private String lang = "en", number = "", caller = "";
    private long handledAt;

    static boolean running;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_ON, "Call assistant on", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_CALL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH));
        Notification on = base(CH_ON).setContentTitle("ZORIVA call assistant is on")
                .setContentText("Zoriva tells you who is calling. Tap Stop to switch it off.")
                .addAction(new Notification.Action.Builder(null, "Stop", pi(ACTION_STOP, 3)).build()).build();
        if (Build.VERSION.SDK_INT >= 30) startForeground(N_ON, on, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(N_ON, on);

        tts = new TextToSpeech(this, s -> ttsOk = s == TextToSpeech.SUCCESS);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { if ("ask".equals(id)) ui.post(() -> listen()); }
            @Override public void onError(String id) { if ("ask".equals(id)) ui.post(() -> listen()); }
        });

        rx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String st = i.getStringExtra(TelephonyManager.EXTRA_STATE);
                if (TelephonyManager.EXTRA_STATE_RINGING.equals(st)) {
                    String num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER); // needs "call logs" permission
                    if (num == null && System.currentTimeMillis() - handledAt < 4000) return; // Android sends the ring twice
                    if (System.currentTimeMillis() - handledAt < 4000 && num != null && num.equals(number)) return;
                    handledAt = System.currentTimeMillis();
                    number = num == null ? "" : num;
                    caller = lookup(number);
                    ringing();
                } else {
                    stopListening();
                    getSystemService(NotificationManager.class).cancel(N_CALL);
                }
            }
        };
        IntentFilter f = new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_EXPORTED); else registerReceiver(rx, f);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? null : i.getAction();
        if (ACTION_ANSWER.equals(a)) answer();
        else if (ACTION_DECLINE.equals(a)) decline(false);
        else if (ACTION_STOP.equals(a)) { stopSelf(); return START_NOT_STICKY; }
        else if (i != null && i.getStringExtra("lang") != null) lang = i.getStringExtra("lang");
        return START_STICKY;
    }

    private Notification.Builder base(String ch) {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new Notification.Builder(this, ch).setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE));
    }

    private PendingIntent pi(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, CallAssistant.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    private String lookup(String num) {
        if (num == null || num.isEmpty() || checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return "";
        try (Cursor c = getContentResolver().query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num)),
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        return "";
    }

    private String who() {
        if (!caller.isEmpty()) return caller;
        if (!number.isEmpty()) return number.replaceAll("(.)", "$1 ").trim(); // read digits one by one
        switch (lang) { case "ur": return "کوئی"; case "ar": return "شخص ما"; case "bn": return "কেউ"; default: return "Someone"; }
    }

    private String ask() {
        switch (lang) {
            case "ur": return who() + " آپ کو کال کر رہے ہیں۔ اٹھاؤں یا کاٹ دوں؟";
            case "ar": return who() + " يتصل بك. أرد أم أرفض؟";
            case "bn": return who() + " তোমাকে কল করছে। ধরব নাকি কেটে দেব?";
            default: return who() + " is calling you. Should I answer or decline?";
        }
    }

    private void ringing() {
        Notification n = base(CH_CALL).setContentTitle((caller.isEmpty() ? (number.isEmpty() ? "Incoming call" : number) : caller) + " is calling")
                .setContentText("Say \"answer\" or \"decline\", or tap a button.").setCategory(Notification.CATEGORY_CALL)
                .addAction(new Notification.Action.Builder(null, "Answer", pi(ACTION_ANSWER, 4)).build())
                .addAction(new Notification.Action.Builder(null, "Decline", pi(ACTION_DECLINE, 5)).build()).build();
        getSystemService(NotificationManager.class).notify(N_CALL, n);
        if (!ttsOk) { listen(); return; }
        Locale loc = Locale.forLanguageTag(tag(lang));
        if (tts.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) tts.setLanguage(loc); else tts.setLanguage(Locale.US);
        tts.speak(ask(), TextToSpeech.QUEUE_FLUSH, null, "ask");
    }

    private static String tag(String l) {
        switch (l) { case "ur": return "ur-PK"; case "ar": return "ar-SA"; case "bn": return "bn-BD"; default: return "en-US"; }
    }

    private void listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED || !SpeechRecognizer.isRecognitionAvailable(this)) return;
        stopListening();
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            @Override public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null) for (String t : r) if (decide(t)) return;
            }
            @Override public void onError(int e) {}
            @Override public void onReadyForSpeech(Bundle b) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float v) {}
            @Override public void onBufferReceived(byte[] b) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onPartialResults(Bundle b) {}
            @Override public void onEvent(int t, Bundle b) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag(lang));
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        sr.startListening(i);
    }

    /** The owner's spoken answer, in English, Urdu (also typed in Roman letters), Arabic or Bengali. */
    private boolean decide(String said) {
        String s = said.toLowerCase(Locale.ROOT);
        boolean msg = s.matches(".*(message|msg|text|tell|bata|bol d|keh d|بتا|کہہ|بول|میسج|پیغام|قل له|رسالة|বলে দাও|মেসেজ).*");
        if (s.matches(".*(decline|reject|cut|busy|no\\b|nahi|nahin|kaat|kat do|نہیں|کاٹ|مت|رفض|ارفض|لا\\b|কেটে|না\\b).*")) { decline(msg); return true; }
        if (s.matches(".*(answer|accept|pick|yes|haan|han\\b|ji\\b|utha|ہاں|جی|اٹھا|رد|نعم|أجب|ধরো|ধরব|হ্যাঁ).*")) { answer(); return true; }
        return false;
    }

    private void answer() {
        stopListening();
        getSystemService(NotificationManager.class).cancel(N_CALL);
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return;
        try { getSystemService(TelecomManager.class).acceptRingingCall(); } catch (Exception ignored) {}
    }

    private void decline(boolean offerMessage) {
        stopListening();
        getSystemService(NotificationManager.class).cancel(N_CALL);
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
            try { getSystemService(TelecomManager.class).endCall(); } catch (Exception ignored) {}
        }
        if (!number.isEmpty()) { // a ready message the owner can check and send
            String body;
            switch (lang) {
                case "ur": body = "معذرت، میں ابھی بات نہیں کر سکتا۔ بعد میں کال کرتا ہوں۔"; break;
                case "ar": body = "آسف، لا أستطيع الرد الآن. سأتصل بك لاحقًا."; break;
                case "bn": body = "দুঃখিত, এখন কথা বলতে পারছি না। পরে ফোন করছি।"; break;
                default: body = "Sorry, I can't talk right now. I'll call you back later.";
            }
            Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Notification n = base(CH_CALL).setContentTitle("Send " + (caller.isEmpty() ? number : caller) + " a message?")
                    .setContentText(body).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(this, 6, sms, PendingIntent.FLAG_IMMUTABLE)).build();
            getSystemService(NotificationManager.class).notify(N_MSG, n);
        }
    }

    private void stopListening() { if (sr != null) { try { sr.destroy(); } catch (Exception ignored) {} sr = null; } }

    @Override
    public void onDestroy() {
        running = false;
        try { unregisterReceiver(rx); } catch (Exception ignored) {}
        stopListening();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
