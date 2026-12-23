package vn.edu.course.helloworld;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import java.lang.ref.WeakReference;

/** Keeps call audio alive while the call is in the background. */
public class CallScreenService extends Service {
    interface Listener { void hangup(); }
    static WeakReference<Listener> listener = new WeakReference<>(null);
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("zolo_call",getString(R.string.call_service_title),NotificationManager.IMPORTANCE_LOW));
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if(intent == null) {stopSelf();return START_NOT_STICKY;}
        if("END".equals(intent.getAction())) {Listener l=listener.get();if(l!=null) l.hangup();stopSelf();return START_NOT_STICKY;}
        Intent launch=intent.getParcelableExtra("launch");
        if(launch==null) launch=new Intent(this,CallActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open=PendingIntent.getActivity(this,20,launch,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end=PendingIntent.getService(this,21,new Intent(this,CallScreenService.class).setAction("END"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(this,"zolo_call")
            .setSmallIcon(R.drawable.ic_call).setContentTitle(getString(R.string.call_service_title))
            .setContentText(getString(R.string.call_audio_notification))
            .setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null,getString(R.string.call_end_action),end).build()).build();
        try {
            int types=Build.VERSION.SDK_INT>=30 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0;
            if(Build.VERSION.SDK_INT>=29) startForeground(640,notification,types);else startForeground(640,notification);
        } catch(RuntimeException error) {android.util.Log.w("CallScreenService","Could not start call audio service",error);stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
