package com.rr.helper;

import android.text.format.Formatter;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import java.util.List;

final class PartitioningPage {
    static void bind(Mainactivity activity) {
        MaterialButton check=activity.findViewById(R.id.check_partitions);
        TextView status=activity.findViewById(R.id.partition_check_status);
        LinearLayout list=activity.findViewById(R.id.partition_check_results);
        check.setOnClickListener(view -> {
            check.setEnabled(false);status.setText(R.string.checking_partition_space);
            new Thread(() -> {
                List<PartitionSpace.Info> values=null;String failure=null;
                try { values=PartitionSpace.read(activity.getApplicationContext()); }
                catch(Exception error) { failure=error.getMessage(); }
                List<PartitionSpace.Info> result=values;String error=failure;
                activity.runOnUiThread(() -> {
                    if(activity.isFinishing() || activity.isDestroyed())return;
                    check.setEnabled(true);
                    if(error!=null) { status.setText(error);return; }
                    list.removeAllViews();status.setText(result.isEmpty()?activity.getString(R.string.no_partitions_found):"");
                    for(PartitionSpace.Info info:result) {
                        MaterialCardView card=(MaterialCardView)activity.getLayoutInflater().inflate(R.layout.partition_space_card,list,false);
                        ((TextView)card.findViewById(R.id.partition_space_name)).setText(info.node+" · "+(info.name.isEmpty()?info.role:info.name));
                        String details=activity.getString(R.string.partition_space_identity,info.device,info.filesystem,Formatter.formatFileSize(activity,info.size));
                        if(info.available)details+="\n\n"+activity.getString(R.string.partition_space_usage,Formatter.formatFileSize(activity,info.used),Formatter.formatFileSize(activity,info.free));
                        else details+="\n\n"+activity.getString(R.string.partition_free_unavailable)+(info.error.isEmpty()?"":"\n"+info.error);
                        ((TextView)card.findViewById(R.id.partition_space_details)).setText(details);list.addView(card);
                    }
                });
            },"partition-space-check").start();
        });
    }
}
