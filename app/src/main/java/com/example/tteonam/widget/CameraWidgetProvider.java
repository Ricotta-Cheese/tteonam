package com.example.tteonam.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import androidx.core.app.TaskStackBuilder;

import com.example.tteonam.CameraActivity;
import com.example.tteonam.MainActivity;
import com.example.tteonam.R;
import com.example.tteonam.util.TnLog;

// 홈 화면 위젯: 누르면 앱 홈을 거치지 않고 바로 촬영 화면(CameraActivity)
//   - 뒤로 가기를 누르면 홈 화면(MainActivity)으로 가도록 [Main, Camera] 순서로 쌓아서 염
//   - 로그인이 안 돼 있으면 CameraActivity(AuthenticatedActivity)가 알아서 로그인 화면으로 보냄
//   - 위젯 내용은 바뀌지 않으므로 주기적 갱신 없음 (camera_widget_info.xml의 updatePeriodMillis=0)
public class CameraWidgetProvider extends AppWidgetProvider {

    private static final int REQUEST_CAMERA = 1001;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_camera);
            views.setOnClickPendingIntent(R.id.widgetRoot, cameraIntent(context));
            manager.updateAppWidget(id, views);
        }
        TnLog.d(TnLog.CAMERA, "위젯 갱신: " + appWidgetIds.length + "개");
    }

    private static PendingIntent cameraIntent(Context context) {
        Intent main = new Intent(context, MainActivity.class);
        Intent camera = new Intent(context, CameraActivity.class);
        // Android 12 이상은 PendingIntent에 FLAG_IMMUTABLE(또는 MUTABLE) 지정이 필수
        return TaskStackBuilder.create(context)
                .addNextIntent(main)
                .addNextIntent(camera)
                .getPendingIntent(REQUEST_CAMERA, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
