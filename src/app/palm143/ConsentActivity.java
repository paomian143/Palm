package app.palm143;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.view.Window;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Color;

import java.util.concurrent.CountDownLatch;

/**
 * Transparent one-shot activity that asks the system for screen-capture
 * consent and hands the result to {@link Media}. The manifest entry should
 * use a translucent no-title theme, exported=false, and configChanges that
 * keep the instance alive across rotation.
 */
public class ConsentActivity extends Activity {

    private static final int REQUEST_CAPTURE = 1001;

    /** Armed by Media before launching; counted down when a result lands. */
    public static volatile CountDownLatch latch;

    private boolean launched;

    /** Create a fresh latch for the next consent round and return it. */
    static synchronized CountDownLatch arm() {
        latch = new CountDownLatch(1);
        return latch;
    }

    private static void signal() {
        CountDownLatch l = latch;
        if (l != null) {
            l.countDown();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Media.init(this);

        // Stay invisible: no title, fully transparent window.
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0f);
        }
        setFinishOnTouchOutside(false);

        if (savedInstanceState != null) {
            launched = savedInstanceState.getBoolean("launched", false);
        }
        if (launched) {
            // Recreated while the system dialog is up; the result will be
            // delivered to this instance, so do not ask twice.
            return;
        }
        launched = true;

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            Media.onConsentDenied("MediaProjectionManager unavailable");
            signal();
            finish();
            return;
        }
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_CAPTURE);
        } catch (Exception e) {
            Media.onConsentDenied("createScreenCaptureIntent failed: " + e.getMessage());
            signal();
            finish();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("launched", launched);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CAPTURE) {
            return;
        }
        try {
            if (resultCode == RESULT_OK && data != null) {
                Media.onConsentResult(resultCode, data, this);
            } else {
                Media.onConsentDenied("user denied screen capture consent");
            }
        } finally {
            signal();
            finish();
        }
    }
}
