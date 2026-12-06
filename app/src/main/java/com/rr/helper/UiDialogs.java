package com.rr.helper;

import android.content.Context;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.shape.MaterialShapeDrawable;

final class UiDialogs {
    static MaterialAlertDialogBuilder builder(Context context) {
        return new RedBuilder(context);
    }

    private static final class RedBuilder extends MaterialAlertDialogBuilder {
        private final Context owner;
        RedBuilder(Context context) {
            super(context);
            owner = context;
            if (getBackground() instanceof MaterialShapeDrawable) {
                ((MaterialShapeDrawable) getBackground()).setStroke(
                        context.getResources().getDisplayMetrics().density,
                        ContextCompat.getColor(context, R.color.outline_red));
            }
        }

        @Override public AlertDialog show() {
            AlertDialog dialog = super.show();
            if (owner instanceof Mainactivity) ((Mainactivity) owner).trackDialog(dialog);
            return dialog;
        }
    }
}
