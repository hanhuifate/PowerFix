package com.operit.powerfix;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

// Only the specific verified APK can be shared, with a temporary read grant.
public final class UpdateProvider extends ContentProvider {
    static final String MIME="application/vnd.android.package-archive";
    static Uri uri(String digest) { return Uri.parse("content://com.operit.powerfix.update/"+digest); }
    static File file(Context c,String digest) {
        if(digest==null || !digest.matches("[a-f0-9]{64}")) throw new SecurityException();
        return new File(c.getCacheDir(),"powerfix-"+digest+".apk");
    }
    private File checked(Uri u) {
        String id=u.getLastPathSegment();
        if(!uri(id).equals(u)) throw new SecurityException();
        return file(getContext(),id);
    }
    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { checked(u); return MIME; }
    @Override public ParcelFileDescriptor openFile(Uri u,String mode) throws FileNotFoundException {
        if(!"r".equals(mode)) throw new SecurityException();
        return ParcelFileDescriptor.open(checked(u),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri u,String[] cols,String filter,String[] args,String order) {
        File f=checked(u);
        if(cols==null) cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor=new MatrixCursor(cols,1);
        MatrixCursor.RowBuilder row=cursor.newRow();
        for(String key:cols) {
            if(OpenableColumns.DISPLAY_NAME.equals(key)) row.add("PowerFix.apk");
            else if(OpenableColumns.SIZE.equals(key)) row.add(f.length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String f,String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String f,String[] args) { throw new UnsupportedOperationException(); }
}
