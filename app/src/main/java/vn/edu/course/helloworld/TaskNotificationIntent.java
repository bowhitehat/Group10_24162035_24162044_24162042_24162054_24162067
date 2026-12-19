package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.util.Map;

/** A unique destination per account, Space and Task; never opens arbitrary remote URLs. */
final class TaskNotificationIntent {
    static Intent create(Context context, Map<String, String> data) {
        try {
            long space = Long.parseLong(data.get("spaceId"));
            long task = Long.parseLong(data.get("taskId"));
            long recipient = Long.parseLong(data.get("recipientId"));
            if (space <= 0 || task <= 0 || recipient <= 0) return null;
            return CollaborationActivity.forTask(context, space, task, recipient)
                    .setData(Uri.parse("zolo://task/" + recipient + "/" + space + "/" + task));
        } catch (RuntimeException invalidPayload) { return null; }
    }
}
