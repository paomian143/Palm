package app.palm143;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Serves the downloaded update APK from cacheDir to the installer
 *  (own tiny FileProvider, no AndroidX). */
public class ApkProvider extends ContentProvider {
    public static Uri uriFor(Context ctx, File apk) {
        return new Uri.Builder().scheme("content")
                .authority(ctx.getPackageName() + ".apk")
                .appendPath(apk.getName()).build();
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        File dir = getContext().getCacheDir();
        File file = new File(dir, uri.getLastPathSegment());
        // Only ever serve files inside cacheDir.
        try {
            if (!file.getCanonicalPath().startsWith(
                    dir.getCanonicalPath())) {
                throw new FileNotFoundException("outside cache");
            }
        } catch (java.io.IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        return ParcelFileDescriptor.open(file,
                ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }
    @Override public Cursor query(Uri u, String[] p, String s,
                                  String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s,
                                 String[] a) { return 0; }
}
