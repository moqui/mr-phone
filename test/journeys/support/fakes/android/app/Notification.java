package android.app;

import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/** A built notification: Android's fields, and what a builder set that a person sees (title, text, style, people). */
public class Notification {
    public static final String CATEGORY_CALL = "call", CATEGORY_MESSAGE = "msg";
    public static final int VISIBILITY_PUBLIC = 1, VISIBILITY_PRIVATE = 0, VISIBILITY_SECRET = -1, FLAG_ONLY_ALERT_ONCE = 8, FLAG_ONGOING_EVENT = 2;
    public String channelId, category; public int visibility, flags, priority, icon;
    public Notification publicVersion; public PendingIntent contentIntent, fullScreenIntent;
    public Bundle extras = new Bundle();
    public Action[] actions = new Action[0];
    public boolean ongoing, autoCancel, onlyAlertOnce, chronometer, fullScreenHighPriority;
    public long when;
    public CharSequence title, text;
    /** The style: "incoming call", "ongoing call" or "messaging", with its people and messages. */
    public String style; public final List<String> people = new ArrayList<>(); public final List<String> messages = new ArrayList<>();
    public boolean groupConversation; public int foregroundBehavior;
    public String getChannelId() { return channelId; }
    public static class Action {
        public CharSequence title; public PendingIntent actionIntent; public int semantic; public boolean remoteInput, showsUserInterface = true;
        public Action(CharSequence t, PendingIntent p) { title = t; actionIntent = p; }
        @Override public String toString() { return String.valueOf(title); }
    }
    /** Every word a person can read on it. */
    public String words() {
        StringBuilder b = new StringBuilder();
        b.append(title).append(" | ").append(text).append(" | ").append(people).append(" | ").append(messages).append(" |");
        for (Action a : actions) b.append(' ').append(a.title);
        return b.toString();
    }
    @Override public String toString() { return "Notification{" + channelId + " " + style + " " + words() + "}"; }
}
