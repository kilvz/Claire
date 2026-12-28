package com.wangzan101.mika.cap.phone.a11y;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;

/** A display that draws its own text (like some system calculators): text cannot be read from nodes, only reported via events when it changes. Tap to add another 7, long-press to clear. */
public class EventOnlyTextActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(new Display(this), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 400));
        setContentView(page);
    }

    private static final class Display extends View {
        private String shown = "";

        Display(Context context) {
            super(context);
            setOnClickListener(v -> show(shown + "7"));
            setOnLongClickListener(v -> { show(""); return true; });
        }

        private void show(String text) {
            shown = text;
            AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED);
            onInitializeAccessibilityEvent(event);
            event.getText().add(text);
            sendAccessibilityEventUnchecked(event);
        }
    }
}
