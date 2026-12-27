package android.app;
public class NotificationChannel {
    public final String id; public final CharSequence name; public int importance; public Object sound = "default"; public boolean vibration = true; public String description;
    public NotificationChannel(String id, CharSequence name, int importance) { this.id = id; this.name = name; this.importance = importance; }
    public String getId() { return id; }
    public CharSequence getName() { return name; }
    public int getImportance() { return importance; }
    public void setSound(Object uri, Object attributes) { sound = uri; }
    public Object getSound() { return sound; }
    public void enableVibration(boolean on) { vibration = on; }
    public boolean shouldVibrate() { return vibration; }
    public void setDescription(String d) { description = d; }
    public String getDescription() { return description; }
}
