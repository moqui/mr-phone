package androidx.core.app;
import android.content.Intent;
import android.os.Bundle;
public class RemoteInput {
    public final String key;
    RemoteInput(String k) { key = k; }
    /** A step puts the typed reply in the intent's extras under "remoteInput", as Android's fill-in does. */
    public static Bundle getResultsFromIntent(Intent i) { Object b = i.extras.get("remoteInput"); return b instanceof Bundle ? (Bundle) b : null; }
    public static class Builder {
        final String key; public Builder(String k) { key = k; }
        public Builder setLabel(CharSequence l) { return this; }
        public RemoteInput build() { return new RemoteInput(key); }
    }
}
