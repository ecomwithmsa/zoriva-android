package com.zorivaai.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;

/**
 * WhatsApp on this phone, through Android's own notification access (the owner switches it on in Android Settings and
 * can switch it off there at any time). Only notifications from WhatsApp and WhatsApp Business are read, and only kept
 * in this phone's memory: the newest 20 messages and the call that is ringing now. Nothing is stored on disk.
 * Replies use the Reply button WhatsApp itself puts on its notification, and the owner confirms each one on the phone.
 */
public class WaListener extends NotificationListenerService {
    static final class Item {
        final long id, at; final String key, from, text; final boolean call; final Notification.Action reply, answer, decline;
        Item(long id, String key, String from, String text, boolean call, Notification.Action reply, Notification.Action answer, Notification.Action decline) {
            this.id = id; this.key = key; this.from = from; this.text = text; this.call = call; this.reply = reply; this.answer = answer; this.decline = decline; this.at = System.currentTimeMillis();
        }
    }
    static final ArrayList<Item> items = new ArrayList<>();
    static volatile boolean connected;
    private static long next = 1;
    static volatile MainActivity page; // set while the app is open, to tell the page at once

    private static boolean ours(String pkg) { return "com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg); }

    @Override public void onListenerConnected() { connected = true; }
    @Override public void onListenerDisconnected() { connected = false; synchronized (items) { items.clear(); } }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !ours(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return; // the "5 new messages" summary
        Bundle x = n.extras; if (x == null) return;
        String from = str(x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        if (from.isEmpty()) from = str(x.getCharSequence(Notification.EXTRA_TITLE));
        String text = str(x.getCharSequence(Notification.EXTRA_TEXT));
        if (from.isEmpty() || from.equalsIgnoreCase("WhatsApp")) return; // status lines such as "Checking for new messages"
        boolean call = Notification.CATEGORY_CALL.equals(n.category);
        Notification.Action reply = null, answer = null, decline = null;
        if (n.actions != null) for (Notification.Action a : n.actions) {
            String t = str(a.title).toLowerCase(Locale.ROOT);
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) { reply = a; continue; }
            int sem = a.getSemanticAction();
            if (sem == Notification.Action.SEMANTIC_ACTION_CALL || t.contains("answer") || t.contains("accept") || t.contains("جواب") || t.contains("قبول")) answer = a;
            else if (sem == Notification.Action.SEMANTIC_ACTION_DELETE || t.contains("decline") || t.contains("reject") || t.contains("hang up") || t.contains("رفض") || t.contains("مسترد")) decline = a;
        }
        if (call && answer == null && decline == null) return; // a missed-call or ongoing-call line, nothing to act on
        Item it;
        synchronized (items) {
            for (int i = items.size() - 1; i >= 0; i--) { Item o = items.get(i); if (o.key.equals(sbn.getKey()) && o.text.equals(text)) return; } // the same notification shown again
            it = new Item(next++, sbn.getKey(), from, text, call, reply, answer, decline);
            items.add(it);
            while (items.size() > 20) items.remove(0);
        }
        MainActivity p = page;
        if (p != null && MainActivity.visible) p.waIncoming(it);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !ours(sbn.getPackageName())) return;
        synchronized (items) { for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).call && items.get(i).key.equals(sbn.getKey())) items.remove(i); } // the call stopped ringing
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString().trim(); }

    static JSONObject json(Item i) {
        JSONObject o = new JSONObject();
        try { o.put("id", i.id).put("from", i.from).put("text", i.call ? "" : i.text).put("call", i.call).put("reply", i.reply != null).put("at", i.at / 1000); } catch (Exception ignored) { }
        return o;
    }
    static String recent() {
        JSONArray a = new JSONArray(); long old = System.currentTimeMillis() - 2 * 3600 * 1000L;
        synchronized (items) { for (Item i : items) if (i.at > old) a.put(json(i)); }
        return a.toString();
    }
    /** The newest message from someone whose name matches, that WhatsApp lets us reply to. */
    static Item findReply(String name) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        synchronized (items) {
            for (int pass = 0; pass < 2; pass++)
                for (int i = items.size() - 1; i >= 0; i--) {
                    Item it = items.get(i); if (it.call || it.reply == null) continue;
                    String f = it.from.toLowerCase(Locale.ROOT);
                    if (n.isEmpty() || (pass == 0 ? f.equals(n) : (f.contains(n) || n.contains(f)))) return it;
                }
        }
        return null;
    }
    static Item ringing() {
        long fresh = System.currentTimeMillis() - 90 * 1000L;
        synchronized (items) { for (int i = items.size() - 1; i >= 0; i--) { Item it = items.get(i); if (it.call && it.at > fresh) return it; } }
        return null;
    }
    /** Sends the text through WhatsApp's own Reply button. Only called after the owner pressed Send. */
    static boolean send(android.content.Context c, Item it, String text) {
        try {
            Intent fill = new Intent(); Bundle b = new Bundle();
            for (RemoteInput r : it.reply.getRemoteInputs()) b.putCharSequence(r.getResultKey(), text);
            RemoteInput.addResultsToIntent(it.reply.getRemoteInputs(), fill, b);
            it.reply.actionIntent.send(c, 0, fill);
            return true;
        } catch (PendingIntent.CanceledException e) { return false; }
    }
    static boolean press(Notification.Action a) {
        try { a.actionIntent.send(); return true; } catch (Exception e) { return false; }
    }
}
