package com.astravydra.operfile;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

/** Bottom sheet dengan judul, isi vertikal, dan tombol selebar layar. */
final class Sheets {
    final BottomSheetDialog dialog;
    private final LinearLayout content;

    Sheets(Context context, String title) {
        dialog = new BottomSheetDialog(context);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pixels(20), pixels(20), pixels(20), pixels(20));
        text(title, 18).setTypeface(null, android.graphics.Typeface.BOLD);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);
    }

    TextView text(String value, int size) {
        TextView view = new TextView(content.getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setPadding(0, 0, 0, pixels(8));
        content.addView(view);
        return view;
    }

    MaterialButton button(String label, int styleAttribute, Runnable action) {
        MaterialButton button = new MaterialButton(content.getContext(), null, styleAttribute);
        button.setText(label);
        button.setAllCaps(false);
        button.setOnClickListener(view -> action.run());
        add(button);
        return button;
    }

    void add(View view) {
        content.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private int pixels(int densityPixels) {
        return Math.round(densityPixels * content.getResources().getDisplayMetrics().density);
    }
}