package com.zorivaai.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ZORIVA AI for Android.
 * Shows the ZORIVA app from zorivaai.com (same account, companion, AI, tasks) and adds what a website cannot do on a phone,
 * through a small bridge that the page calls as window.ZVAndroid:
 *  - Android's own speech recognition and text-to-speech voices,
 *  - opening installed apps by name, and opening links such as WhatsApp chats.
 * Nothing is sent or deleted on the owner's behalf: messages open ready in WhatsApp and the owner taps Send.
 */
public class MainActivity extends Activity {
    private static final String HOME = "https://zorivaai.com/app/";
    private static final int REQ_MIC = 1, REQ_FILE = 2, REQ_CALLS = 3, REQ_CAM = 4, REQ_NOTE = 5;
    static volatile boolean visible;
    private PermissionRequest pendingCamera;
    private String pendingCallLang = "en";

    private WebView web;
    private TextToSpeech tts;
    private boolean ttsReady;
    private volatile boolean askedNotes;
    private SpeechRecognizer recognizer;
    private ValueCallback<Uri[]> fileCallback;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(0xFF05060D);
        getWindow().setNavigationBarColor(0xFF05060D);

        web = new WebView(this);
        web.setBackgroundColor(0xFF05060D);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString() + " ZORIVA-Android/1.2");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new Bridge(), "ZVAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String host = u.getHost();
                if ("https".equals(u.getScheme()) && host != null && (host.equals("zorivaai.com") || host.endsWith(".zorivaai.com"))) return false;
                openExternal(u); // WhatsApp, other websites, phone dialer: open in the right app
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) { // only for zorivaai.com, and only what Android allows
                String host = request.getOrigin() == null ? null : request.getOrigin().getHost();
                if (host == null || !(host.equals("zorivaai.com") || host.endsWith(".zorivaai.com"))) { request.deny(); return; }
                List<String> want = Arrays.asList(request.getResources());
                if (want.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) { // Show Zoriva: the camera, asked for the first time it is used
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE}); return; }
                    if (pendingCamera != null) pendingCamera.deny();
                    pendingCamera = request;
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
                    return;
                }
                if (want.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                } else request.deny();
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) { // payment receipts
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try { startActivityForResult(params.createIntent(), REQ_FILE); } catch (ActivityNotFoundException e) { fileCallback = null; return false; }
                return true;
            }
        });

        tts = new TextToSpeech(this, status -> ttsReady = status == TextToSpeech.SUCCESS);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { js("window.zvAndroidSpeech&&zvAndroidSpeech('start')"); }
            @Override public void onDone(String id) { js("window.zvAndroidSpeech&&zvAndroidSpeech('done')"); }
            @Override public void onError(String id) { js("window.zvAndroidSpeech&&zvAndroidSpeech('error')"); }
        });

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
        if (saved != null) web.restoreState(saved); else web.loadUrl(HOME);
    }

    private void js(String code) { ui.post(() -> web.evaluateJavascript("try{" + code + "}catch(e){}", null)); }

    private void openExternal(Uri u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, u);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            js("window.zvAndroidNote&&zvAndroidNote(" + JSONObject.quote("No app on this phone can open " + u.getScheme() + " links.") + ")");
        }
    }

    private static String tag(String lang) {
        switch (lang == null ? "" : lang) {
            case "ur": return "ur-PK";
            case "ar": return "ar-SA";
            case "bn": return "bn-BD";
            case "hi": return "hi-IN";
            default: return "en-US";
        }
    }

    /** The phone's own file manager: Google Files, Samsung My Files, Xiaomi, Huawei, Oppo or Android's built-in Files. */
    Intent fileManager() {
        PackageManager pm = getPackageManager();
        for (String p : new String[]{"com.google.android.apps.nbu.files", "com.sec.android.app.myfiles", "com.mi.android.globalFileexplorer", "com.android.fileexplorer", "com.huawei.hidisk", "com.coloros.filemanager", "com.oneplus.filemanager", "com.google.android.documentsui", "com.android.documentsui"}) {
            Intent i = pm.getLaunchIntentForPackage(p); if (i != null) return i;
        }
        Intent docs = new Intent(Intent.ACTION_VIEW).setType("vnd.android.document/root");
        return docs.resolveActivity(pm) != null ? docs : null;
    }
    /** A new WhatsApp message or call while the app is open: the page announces it. */
    void waIncoming(WaListener.Item it) { js("window.zvWaIn&&zvWaIn(" + WaListener.json(it).toString() + ")"); }

    private static String result(boolean ok, String msg) {
        try { return new JSONObject().put("ok", ok).put("msg", msg).toString(); } catch (Exception e) { return "{\"ok\":false}"; }
    }

    private void startListening(String lang) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            js("window.zvAndroidHeard&&zvAndroidHeard('', 'not-allowed')");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { js("window.zvAndroidHeard&&zvAndroidHeard('', 'unavailable')"); return; }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    js("window.zvAndroidHeard&&zvAndroidHeard(" + JSONObject.quote(r != null && !r.isEmpty() ? r.get(0) : "") + ", '')");
                }
                @Override public void onError(int error) {
                    String e = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? "no-speech"
                            : error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? "not-allowed" : "error-" + error;
                    js("window.zvAndroidHeard&&zvAndroidHeard('', " + JSONObject.quote(e) + ")");
                }
                @Override public void onReadyForSpeech(Bundle b) { js("window.zvAndroidHeard&&zvAndroidHeard(null, 'listening')"); }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onPartialResults(Bundle b) {}
                @Override public void onEvent(int t, Bundle b) {}
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag(lang));
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        recognizer.startListening(i);
    }

    /** What the ZORIVA page can ask the phone to do. */
    private class Bridge {
        @JavascriptInterface public String platform() { return "android"; }

        @JavascriptInterface public boolean hasVoice(String lang) {
            return ttsReady && tts.isLanguageAvailable(Locale.forLanguageTag(tag(lang))) >= TextToSpeech.LANG_AVAILABLE;
        }

        @JavascriptInterface public boolean speak(String text, String lang, String gender, float rate) {
            if (!ttsReady || text == null || text.isEmpty()) return false;
            Locale loc = Locale.forLanguageTag(tag(lang));
            if (tts.isLanguageAvailable(loc) < TextToSpeech.LANG_AVAILABLE) return false;
            tts.setLanguage(loc);
            tts.setPitch("male".equals(gender) ? 0.88f : 1.04f);
            tts.setSpeechRate(Math.max(0.5f, Math.min(1.6f, rate)) * 0.95f);
            return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "zv" + System.nanoTime()) == TextToSpeech.SUCCESS;
        }

        @JavascriptInterface public void stopSpeaking() { if (tts != null) tts.stop(); }

        @JavascriptInterface public boolean canListen() { return SpeechRecognizer.isRecognitionAvailable(MainActivity.this); }

        @JavascriptInterface public void listen(String lang) { ui.post(() -> startListening(lang)); }

        @JavascriptInterface public void stopListening() { ui.post(() -> { if (recognizer != null) recognizer.cancel(); }); }

        /** Names of the apps on this phone, so Zoriva knows what she can open. */
        @JavascriptInterface public String apps() {
            JSONArray a = new JSONArray();
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(main, 0)) {
                String label = String.valueOf(r.loadLabel(pm));
                if (a.length() < 200) a.put(label);
            }
            return a.toString();
        }

        @JavascriptInterface public String openApp(String name) {
            if (name == null || name.trim().isEmpty()) return result(false, "No app name was given.");
            String n = name.trim().toLowerCase(Locale.ROOT);
            try {
                Intent special = null;
                if (n.equals("camera")) special = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                else if (n.equals("settings")) special = new Intent(Settings.ACTION_SETTINGS);
                else if (n.equals("dialer") || n.equals("phone")) special = new Intent(Intent.ACTION_DIAL);
                if (special != null) {
                    final Intent go = special.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ui.post(() -> startActivity(go));
                    return result(true, "Opened " + name.trim() + ".");
                }
                Map<String, String> known = new HashMap<>();
                known.put("whatsapp", "com.whatsapp");
                known.put("whatsapp business", "com.whatsapp.w4b");
                known.put("youtube", "com.google.android.youtube");
                known.put("chrome", "com.android.chrome");
                known.put("gmail", "com.google.android.gm");
                known.put("maps", "com.google.android.apps.maps");
                known.put("google maps", "com.google.android.apps.maps");
                PackageManager pm = getPackageManager();
                String pkg = known.get(n);
                Intent launch = pkg != null ? pm.getLaunchIntentForPackage(pkg) : null;
                if (launch == null && (n.equals("files") || n.equals("file manager") || n.equals("my files") || n.equals("file explorer"))) launch = fileManager();
                String label = name.trim();
                if (launch == null) { // match the name shown under the app icon
                    Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
                    ResolveInfo best = null;
                    for (ResolveInfo r : all) { if (String.valueOf(r.loadLabel(pm)).equalsIgnoreCase(n)) { best = r; break; } }
                    if (best == null) for (ResolveInfo r : all) { if (String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT).contains(n)) { best = r; break; } }
                    if (best != null) { launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName); label = String.valueOf(best.loadLabel(pm)); }
                }
                if (launch == null) return result(false, "I couldn't find an app called " + name.trim() + " on this phone.");
                final Intent go = launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ui.post(() -> startActivity(go));
                return result(true, "Opened " + label + ".");
            } catch (Exception e) {
                return result(false, "Couldn't open " + name.trim() + ": " + e.getMessage());
            }
        }

        /** The call assistant: asks for the call permissions once, then runs while switched on. */
        @JavascriptInterface public boolean callAssistantOn() { return CallAssistant.running; }

        @JavascriptInterface public String callAssistant(boolean on, String lang) {
            if (!on) { stopService(new Intent(MainActivity.this, CallAssistant.class)); return result(true, "Call assistant is off."); }
            ArrayList<String> need = new ArrayList<>();
            String[] all = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.RECORD_AUDIO};
            for (String p : all) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
            pendingCallLang = lang;
            if (!need.isEmpty()) { ui.post(() -> requestPermissions(need.toArray(new String[0]), REQ_CALLS)); return result(false, "Please allow the permissions Android is asking for."); }
            startCallAssistant(lang);
            return result(true, "Call assistant is on.");
        }

        /** The reminders on the account, so they also arrive when this app is closed. */
        @JavascriptInterface public void setReminders(String json) {
            try {
                JSONArray a = new JSONArray(json);
                Reminders.set(MainActivity.this, a);
                if (a.length() > 0 && Build.VERSION.SDK_INT >= 33 && !askedNotes && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    askedNotes = true;
                    ui.post(() -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTE));
                }
            } catch (Exception ignored) { }
        }

        @JavascriptInterface public String shownReminders() { return Reminders.takeShown(MainActivity.this); }

        /** WhatsApp: Android's notification access, switched on by the owner in Android Settings. */
        @JavascriptInterface public String waStatus() {
            boolean on = false;
            try { String l = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners"); on = l != null && l.contains(getPackageName()); } catch (Exception ignored) { }
            try { return new JSONObject().put("access", on).put("connected", WaListener.connected).toString(); } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public void waAccess() { ui.post(() -> { try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (Exception ignored) { } }); }
        @JavascriptInterface public String waRecent() { return WaListener.recent(); }
        /** Replies to the newest WhatsApp message from this person. The owner sees the exact text and taps Send first. */
        @JavascriptInterface public String waReply(String name, String text) {
            final String t = text == null ? "" : text.trim();
            if (t.isEmpty()) return result(false, "There was no message to send.");
            final WaListener.Item it = WaListener.findReply(name);
            if (it == null) return result(false, "I can only reply to a WhatsApp message that is still in your notifications. Open WhatsApp to reply" + (name == null || name.isEmpty() ? "." : " to " + name.trim() + "."));
            ui.post(() -> new android.app.AlertDialog.Builder(MainActivity.this)
                    .setTitle("Send on WhatsApp to " + it.from + "?").setMessage(t)
                    .setPositiveButton("Send", (d, w) -> { boolean ok = WaListener.send(MainActivity.this, it, t); js("window.zvPhoneDone&&zvPhoneDone(" + result(ok, ok ? "Sent to " + it.from + " on WhatsApp." : "WhatsApp did not accept the reply. Open WhatsApp to send it.") + ")"); })
                    .setNegativeButton("Don't send", (d, w) -> js("window.zvPhoneDone&&zvPhoneDone(" + result(false, "Not sent.") + ")"))
                    .setCancelable(false).show());
            return result(true, "Showing you the message to " + it.from + ". Tap Send to send it.");
        }
        /** Answers or declines the WhatsApp call that is ringing now, with WhatsApp's own buttons. */
        @JavascriptInterface public String waCall(String what) {
            WaListener.Item it = WaListener.ringing();
            if (it == null) return result(false, "No WhatsApp call is ringing now.");
            boolean answer = "answer".equals(what);
            android.app.Notification.Action a = answer ? it.answer : it.decline;
            if (a == null) return result(false, "WhatsApp did not offer that button for this call. Use the WhatsApp screen.");
            boolean ok = WaListener.press(a);
            return result(ok, ok ? (answer ? "Answered " : "Declined ") + it.from + "'s WhatsApp call." : "WhatsApp did not respond. Use the WhatsApp screen.");
        }
        /** Opens a folder in the phone's file manager. Android lets apps open Downloads directly; other folders open the file manager. */
        @JavascriptInterface public String openFolder(String name) {
            String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            try {
                if (n.isEmpty() || n.contains("download")) {
                    final Intent d = new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (d.resolveActivity(getPackageManager()) != null) { ui.post(() -> startActivity(d)); return result(true, "Opened Downloads."); }
                }
                Intent f = fileManager();
                if (f == null) return result(false, "I couldn't find a file manager on this phone.");
                final Intent go = f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ui.post(() -> startActivity(go));
                return result(true, n.isEmpty() || n.contains("download") ? "Opened your files." : "Opened your files. Android doesn't let apps jump straight to " + name.trim() + ", so please tap it there.");
            } catch (Exception e) { return result(false, "Couldn't open your files."); }
        }

        @JavascriptInterface public String openUrl(String url) {
            try {
                Uri u = Uri.parse(url == null ? "" : url.trim());
                String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
                if (!(sc.equals("https") || sc.equals("http") || sc.equals("whatsapp") || sc.equals("tel") || sc.equals("sms") || sc.equals("mailto") || sc.equals("geo"))) {
                    return result(false, "That kind of link isn't allowed.");
                }
                ui.post(() -> openExternal(u)); // tel: only opens the dialer; the owner presses Call
                return result(true, "Opened " + url.trim() + ".");
            } catch (Exception e) {
                return result(false, "Couldn't open that link.");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == REQ_CALLS) {
            boolean phone = checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (phone) startCallAssistant(pendingCallLang);
            js("window.zvAndroidCalls&&zvAndroidCalls(" + phone + ")");
            return;
        }
        if (code == REQ_CAM && pendingCamera != null) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) pendingCamera.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE}); else pendingCamera.deny();
            pendingCamera = null;
            return;
        }
        if (code == REQ_MIC) js("window.zvAndroidMic&&zvAndroidMic(" + (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) + ")");
    }

    private void startCallAssistant(String lang) {
        Intent i = new Intent(this, CallAssistant.class).putExtra("lang", lang == null ? "en" : lang);
        startForegroundService(i);
        js("window.zvAndroidCalls&&zvAndroidCalls(true)");
    }

    @Override
    protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (code == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    protected void onResume() { super.onResume(); visible = true; WaListener.page = this; }

    @Override
    protected void onPause() { super.onPause(); visible = false; if (tts != null) tts.stop(); if (recognizer != null) recognizer.cancel(); }

    @Override
    protected void onDestroy() {
        if (WaListener.page == this) WaListener.page = null;
        if (tts != null) tts.shutdown();
        if (recognizer != null) recognizer.destroy();
        web.destroy();
        super.onDestroy();
    }
}
