package org.moqui.mobile;

import android.app.Activity;
import android.content.Context;
import android.widget.Button;

/** The report editor's recorder as the code calls it: trace(code) keeps the code of each recent app action. */
public final class IssueReport {
    public static void initialize(Context c) {}
    public static void trace(String code) { fake.Phone.now.traces.add(code); }
    public static Button menu(Activity host) {
        Button trigger = new Button(host);
        trigger.setText("⋮");
        trigger.setContentDescription("More options");
        return trigger;
    }
    public static void add(Activity host, Object menu) {}
    public static void show(Activity host) { fake.Phone.now.logs.add("report editor opened"); }
}
