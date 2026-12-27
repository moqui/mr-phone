package androidx.core.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.List;

/** NotificationCompat as the code builds with it; build() gives a Notification with what a person sees. */
public class NotificationCompat {
    public static final String CATEGORY_CALL = "call", CATEGORY_MESSAGE = "msg";
    public static final int PRIORITY_MIN = -2, PRIORITY_LOW = -1, PRIORITY_DEFAULT = 0, PRIORITY_HIGH = 1, PRIORITY_MAX = 2;
    public static final int VISIBILITY_PUBLIC = 1, VISIBILITY_PRIVATE = 0, VISIBILITY_SECRET = -1, FOREGROUND_SERVICE_IMMEDIATE = 1;

    public abstract static class Style { abstract void apply(Notification n); }

    public static class CallStyle extends Style {
        final String kind; final Person person; final PendingIntent decline, answer, hangUp;
        CallStyle(String k, Person p, PendingIntent d, PendingIntent a, PendingIntent h) { kind = k; person = p; decline = d; answer = a; hangUp = h; }
        public static CallStyle forIncomingCall(Person p, PendingIntent decline, PendingIntent answer) { return new CallStyle("incoming call", p, decline, answer, null); }
        public static CallStyle forOngoingCall(Person p, PendingIntent hangUp) { return new CallStyle("ongoing call", p, null, null, hangUp); }
        void apply(Notification n) {
            n.style = kind;
            n.people.add(String.valueOf(person.name));
            List<Notification.Action> a = new ArrayList<>();
            if (decline != null) a.add(new Notification.Action("Decline", decline));
            if (answer != null) a.add(new Notification.Action("Answer", answer));
            if (hangUp != null) a.add(new Notification.Action("Hang up", hangUp));
            List<Notification.Action> all = new ArrayList<>(a);
            for (Notification.Action x : n.actions) all.add(x);
            n.actions = all.toArray(new Notification.Action[0]);
        }
    }

    public static class MessagingStyle extends Style {
        final Person user; boolean group; final List<String> lines = new ArrayList<>(); final List<String> senders = new ArrayList<>();
        public MessagingStyle(Person user) { this.user = user; }
        public MessagingStyle setGroupConversation(boolean g) { group = g; return this; }
        public MessagingStyle addMessage(CharSequence text, long time, Person sender) {
            lines.add(String.valueOf(text)); senders.add(sender == null ? String.valueOf(user.name) : String.valueOf(sender.name) + (sender.icon != null ? " (photo)" : ""));
            return this;
        }
        void apply(Notification n) { n.style = "messaging"; n.groupConversation = group; n.people.addAll(senders); n.messages.addAll(lines); }
    }

    public static class Action {
        public static final int SEMANTIC_ACTION_NONE = 0, SEMANTIC_ACTION_REPLY = 1, SEMANTIC_ACTION_MARK_AS_READ = 2;
        final Notification.Action built;
        Action(Notification.Action a) { built = a; }
        public static class Builder {
            final Notification.Action a;
            public Builder(int icon, CharSequence title, PendingIntent intent) { a = new Notification.Action(title, intent); }
            public Builder addRemoteInput(RemoteInput r) { a.remoteInput = true; return this; }
            public Builder setAllowGeneratedReplies(boolean b) { return this; }
            public Builder setSemanticAction(int s) { a.semantic = s; return this; }
            public Builder setShowsUserInterface(boolean b) { a.showsUserInterface = b; return this; }
            public Action build() { return new Action(a); }
        }
    }

    public static class Builder {
        final Notification n = new Notification(); Style style; final List<Notification.Action> actions = new ArrayList<>();
        public Builder(Context c, String channel) { n.channelId = channel; }
        public Builder setSmallIcon(int i) { n.icon = i; return this; }
        public Builder setCategory(String c) { n.category = c; return this; }
        public Builder setPriority(int p) { n.priority = p; return this; }
        public Builder setOngoing(boolean b) { n.ongoing = b; return this; }
        public Builder setAutoCancel(boolean b) { n.autoCancel = b; return this; }
        public Builder setOnlyAlertOnce(boolean b) { n.onlyAlertOnce = b; return this; }
        public Builder setContentIntent(PendingIntent p) { n.contentIntent = p; return this; }
        public Builder setFullScreenIntent(PendingIntent p, boolean high) { n.fullScreenIntent = p; n.fullScreenHighPriority = high; return this; }
        public Builder setContentTitle(CharSequence t) { n.title = t; return this; }
        public Builder setContentText(CharSequence t) { n.text = t; return this; }
        public Builder setStyle(Style s) { style = s; return this; }
        public Builder addAction(int icon, CharSequence title, PendingIntent p) { actions.add(new Notification.Action(title, p)); return this; }
        public Builder addAction(Action a) { actions.add(a.built); return this; }
        public Builder setUsesChronometer(boolean b) { n.chronometer = b; return this; }
        public Builder setWhen(long w) { n.when = w; return this; }
        public Builder setVisibility(int v) { n.visibility = v; return this; }
        public Builder setPublicVersion(Notification p) { n.publicVersion = p; return this; }
        public Builder setForegroundServiceBehavior(int b) { n.foregroundBehavior = b; return this; }
        public Builder addExtras(Bundle b) { n.extras.putAll(b); return this; }
        public Notification build() {
            n.actions = actions.toArray(new Notification.Action[0]);
            if (style != null) style.apply(n);
            return n;
        }
    }
}
