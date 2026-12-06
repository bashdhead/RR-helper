package com.rr.helper;

import static androidx.core.content.ContextCompat.getString;

import android.app.Dialog;
import android.view.View;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;

public enum dialogCreator {
    ;

    public static void basicDialog(Dialog dialog, String text, String b1, String b2, boolean cancel) {
        basicDialog(dialog,text,b1,b2,cancel, "Cancel");
    }

    public static void basicDialog(Dialog dialog, String text, String b1, String b2, boolean cancel,String b3){
        MaterialButton button1 = dialog.findViewById(R.id.button1);
        MaterialButton button2 = dialog.findViewById(R.id.button2);
        MaterialButton button3 = dialog.findViewById(R.id.button3);
        TextView message = dialog.findViewById(R.id.message);

        message.setText(text);

        if (b1.isEmpty()){
            button1.setVisibility(View.GONE);
        }
        else{
            button1.setVisibility(View.VISIBLE);
            button1.setText(b1);
        }
        if (b2.isEmpty()){
            button2.setVisibility(View.GONE);
        }
        else{
            button2.setVisibility(View.VISIBLE);
            button2.setText(b2);
        }

        if (cancel){
            if (b3.isEmpty()) {
                button3.setVisibility(View.GONE);
            } else {
                button3.setVisibility(View.VISIBLE);
                button3.setText(b3);
            }
            dialog.setCancelable(true);
        }else{
            button3.setVisibility(View.GONE);
            dialog.setCancelable(false);
        }
        dialog.show();
    }
}
