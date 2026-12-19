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

    @NonNull @Override public Dialog onCreateDialog(Bundle state) {
        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.tv1_home_notifications)
                .setMessage(requireArguments().getString("message"))
                .setPositiveButton(R.string.tv1_home_read_notifications, (dialog, which) -> {
                    if (getActivity() instanceof HomeActivity) {
                        ((HomeActivity) getActivity()).markNotificationsRead();
                    }
                }).create();
    }
}
