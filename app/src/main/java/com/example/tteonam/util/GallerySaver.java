package com.example.tteonam.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

// 사진 바이트(JPEG)를 폰 갤러리의 Pictures/떠남 폴더에 저장 (앨범 > 길게 눌러 다운로드)
//   - Android 10(API 29) 이상: MediaStore에 바로 저장 (권한 필요 없음)
//   - Android 9 이하: 공용 Pictures 폴더에 파일로 쓰고 미디어 스캔 (WRITE_EXTERNAL_STORAGE 필요)
// 백그라운드 스레드에서 부를 것
public final class GallerySaver {
    public static final String FOLDER = "떠남";

    private GallerySaver() {
    }

    public static void saveJpeg(@NonNull Context context, @NonNull byte[] jpeg,
                                @NonNull String fileName, long takenAt) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, jpeg, fileName, takenAt);
        } else {
            saveToPublicFolder(context, jpeg, fileName);
        }
    }

    private static void saveWithMediaStore(Context context, byte[] jpeg, String fileName, long takenAt) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER);
        if (takenAt > 0) values.put(MediaStore.Images.Media.DATE_TAKEN, takenAt);   // 갤러리에서 촬영 날짜 순서로 보이게
        values.put(MediaStore.Images.Media.IS_PENDING, 1);   // 다 쓰기 전에는 갤러리에 안 보이게

        Uri uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
        if (uri == null) throw new IOException("MediaStore insert 실패");
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) throw new IOException("출력 스트림 없음");
            out.write(jpeg);
        } catch (IOException e) {
            resolver.delete(uri, null, null);   // 반쯤 쓴 파일 정리
            throw e;
        }
        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        resolver.update(uri, values, null, null);
    }

    @SuppressWarnings("deprecation")
    private static void saveToPublicFolder(Context context, byte[] jpeg, String fileName) throws IOException {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("폴더 만들기 실패: " + dir);
        File file = new File(dir, fileName);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(jpeg);
        }
        MediaScannerConnection.scanFile(context, new String[]{file.getAbsolutePath()}, new String[]{"image/jpeg"}, null);
    }
}
