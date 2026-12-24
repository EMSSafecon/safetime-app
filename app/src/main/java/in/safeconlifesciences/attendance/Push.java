package in.safeconlifesciences.attendance;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import java.util.Map;

/** Notifications from the server (Code.gs, sendPushes_). Works even when the app is closed. */
public class Push extends FirebaseMessagingService {
    static final String CHANNEL = "attendance";

    /** False when the APK was built without the GOOGLE_SERVICES_JSON secret. */
    static boolean ready(Context c) {
        try {
            return !FirebaseApp.getApps(c).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Employee logged in on this phone. Empty after logout. */
    static SharedPreferences who(Context c) {
        return c.getSharedPreferences("push", MODE_PRIVATE);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        Map<String, String> d = message.getData();
        String me = who(this).getString("code", "");
        if (me.isEmpty() || !me.equals(d.get("to"))) return; // logged out, or someone else is logged in now
        show(this, text(d, "title"), text(d, "body"), text(d, "open"), text(d, "tag"));
        MainActivity.news();
    }

    static String text(Map<String, String> d, String key) {
        String v = d.get(key);
        return v == null ? "" : v;
    }

    static void show(Context c, String title, String body, String open, String tag) {
        NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            m.createNotificationChannel(new NotificationChannel(CHANNEL, "Leave and attendance alerts", NotificationManager.IMPORTANCE_HIGH));
            b = new Notification.Builder(c, CHANNEL);
        } else {
            b = new Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        }
        // The action makes every notification's tap its own; otherwise all would open the newest page
        Intent tap = new Intent(c, MainActivity.class).setAction("open." + tag).putExtra("open", open)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        b.setSmallIcon(R.drawable.ic_note)
                .setColor(0xff4f46e5)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, tap, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        m.notify(tag, 1, b.build());
    }
}
