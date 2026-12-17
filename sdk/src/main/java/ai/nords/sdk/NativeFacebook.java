package ai.nords.sdk;

import android.content.Context;
import android.os.Bundle;
import com.facebook.FacebookSdk;
import com.facebook.appevents.AppEventsLogger;

/** Invoke only after a fresh privacy check. Refuse to take over another App ID. */
@SuppressWarnings("deprecation")
public final class NativeFacebook {
    private NativeFacebook() {}
    static boolean configured(String id, String token) {
        return id != null && id.matches("[1-9][0-9]{0,31}") &&
            token != null && token.matches("[A-Za-z0-9_-]{1,256}");
    }

    // -1 initializes, 0 completes a tutorial, positive values are one-based levels.
    public static synchronized boolean dispatch(Context context, String id, String token, int level) {
        if (context == null || !configured(id, token) || level < -1) return false;
        try {
            Context app = context.getApplicationContext();
            if (!FacebookSdk.isInitialized()) {
                FacebookSdk.setApplicationId(id);
                FacebookSdk.setClientToken(token);
                FacebookSdk.sdkInitialize(app);
            }
            if (!id.equals(FacebookSdk.getApplicationId()) ||
                !token.equals(FacebookSdk.getClientToken())) return false;
            if (!FacebookSdk.isFullyInitialized()) FacebookSdk.fullyInitialize();
            if (!FacebookSdk.isFullyInitialized()) return false;
            if (level == -1) return true;
            Bundle params = new Bundle();
            params.putString(level == 0 ? "fb_success" : "fb_level",
                             level == 0 ? "1" : Integer.toString(level));
            AppEventsLogger.newLogger(app).logEvent(level == 0 ?
                "fb_mobile_tutorial_completion" : "fb_mobile_level_achieved", params);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }
}
