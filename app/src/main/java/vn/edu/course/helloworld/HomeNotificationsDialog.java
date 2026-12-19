package vn.edu.course.helloworld;

import android.app.Dialog;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Fragment arguments preserve the visible notification snapshot on recreation. */
public class HomeNotificationsDialog extends DialogFragment {
    static final String TAG = "home.notifications";

    static HomeNotificationsDialog create(String message) {
        HomeNotificationsDialog dialog = new HomeNotificationsDialog();
        Bundle arguments = new Bundle();
        arguments.putString("message", message);
        dialog.setArguments(arguments);
        return dialog;
    }

    static HomeNotificationsDialog create(java.util.List<ZoloApi.NotificationDto> rows, long recipient) {
        HomeNotificationsDialog dialog = create("");
        Bundle args = dialog.requireArguments();
        String[] labels = new String[rows.size()];
        long[] spaces = new long[rows.size()], tasks = new long[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            ZoloApi.NotificationDto row = rows.get(i);
            labels[i] = (row.readAt == null ? "● " : "• ") + row.title + "\n" + row.body;
            if ("TASK_ASSIGNED".equals(row.type) && row.data != null) {
                try {
                    spaces[i] = Long.parseLong(row.data.get("spaceId"));
                    tasks[i] = Long.parseLong(row.data.get("taskId"));
                } catch (RuntimeException ignored) { spaces[i] = 0; tasks[i] = 0; }
            }
        }
        args.putStringArray("labels", labels); args.putLongArray("spaces", spaces);
        args.putLongArray("tasks", tasks); args.putLong("recipient", recipient);
        return dialog;
    }

    @NonNull @Override public Dialog onCreateDialog(Bundle state) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.tv1_home_notifications)
                .setMessage(requireArguments().getString("message"))
                .setPositiveButton(R.string.tv1_home_read_notifications, (dialog, which) -> {
                    if (getActivity() instanceof HomeActivity) {
                        ((HomeActivity) getActivity()).markNotificationsRead();
                    }
                });
        String[] labels = requireArguments().getStringArray("labels");
        if (labels != null && labels.length > 0) {
            builder.setMessage(null).setItems(labels, (dialog, which) -> {
                long space = requireArguments().getLongArray("spaces")[which];
                long task = requireArguments().getLongArray("tasks")[which];
                if (space > 0 && task > 0) startActivity(CollaborationActivity.forTask(
                        requireContext(), space, task, requireArguments().getLong("recipient")));
            });
        }
        return builder.create();
    }
}
