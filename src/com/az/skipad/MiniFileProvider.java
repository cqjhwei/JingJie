package com.az.skipad;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 快照文件分享用的最小 ContentProvider。
 *
 * 本项目纯 Java、无 AndroidX，用不了 androidx FileProvider，
 * 这里自研等价物：authorities=com.az.skipad.fileprovider，
 * exported=false + grantUriPermissions=true，分享时临时授权接收方读取。
 * Uri 形如 content://com.az.skipad.fileprovider/snapshots/文件名.txt，
 * 只映射 snapshots/（快照）和 logs/（v3.7 日志包）目录下的文件，
 * 并做目录穿越防护。
 */
public class MiniFileProvider extends ContentProvider {

    static final String AUTHORITY = "com.az.skipad.fileprovider";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** 为快照文件构造分享 Uri。 */
    static Uri uriForFile(File file) {
        return uriForFile(Snapshot.DIR_NAME, file);
    }

    /** 为指定分享目录（snapshots / logs）下的文件构造分享 Uri。 */
    static Uri uriForFile(String dirName, File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(dirName)
                .appendPath(file.getName())
                .build();
    }

    /** Uri → 分享目录内的文件；路径不合法返回 null。 */
    private File fileForUri(Uri uri) {
        if (getContext() == null) return null;
        java.util.List<String> segments = uri.getPathSegments();
        if (segments.size() != 2) return null;
        File dir;
        if (Snapshot.DIR_NAME.equals(segments.get(0))) {
            dir = Snapshot.dir(getContext());
        } else if (LogExport.DIR_NAME.equals(segments.get(0))) {
            dir = LogExport.dir(getContext());
        } else {
            return null;
        }
        try {
            File file = new File(dir, segments.get(1));
            // 目录穿越防护：规范化路径必须仍在分享目录内
            String dirPath = dir.getCanonicalPath();
            String filePath = file.getCanonicalPath();
            if (!filePath.startsWith(dirPath + File.separator)) return null;
            return file;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        File file = fileForUri(uri);
        if (file == null || !file.isFile()) return null;
        MatrixCursor cursor = new MatrixCursor(
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        cursor.addRow(new Object[]{file.getName(), file.length()});
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        // 快照单文件 .txt；v3.3 一键打包分享的全部快照是 .zip，
        // 同样放在 snapshots/ 目录，路径映射逻辑不变
        String path = uri.getPath();
        if (path != null && path.endsWith(".zip")) return "application/zip";
        return "text/plain";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = fileForUri(uri);
        if (file == null || !file.isFile()) {
            throw new FileNotFoundException("分享文件不存在：" + uri);
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("只读分享，不支持 insert");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("只读分享，不支持 update");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("只读分享，不支持 delete");
    }
}
