package org.classecho.app;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public class ExportProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    private File file(Uri u) throws FileNotFoundException {
        if(u.getPathSegments().size()!=1) throw new FileNotFoundException();
        try { File root=new File(getContext().getCacheDir(),"exports").getCanonicalFile(); File f=new File(root,u.getLastPathSegment()).getCanonicalFile();
            if(!root.equals(f.getParentFile()) || !f.isFile()) throw new FileNotFoundException(); return f;
        } catch(IOException e) { throw new FileNotFoundException(e.getMessage()); }
    }
    @Override public ParcelFileDescriptor openFile(Uri u,String mode) throws FileNotFoundException { if(!mode.equals("r")) throw new FileNotFoundException("Read only"); return ParcelFileDescriptor.open(file(u),ParcelFileDescriptor.MODE_READ_ONLY); }
    @Override public String getType(Uri u) { return u.toString().endsWith(".ics")?"text/calendar":u.toString().endsWith(".json")?"application/json":"text/plain"; }
    @Override public Cursor query(Uri u,String[] projection,String selection,String[] args,String order) {
        try { File f=file(u); MatrixCursor c=new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}); c.addRow(new Object[]{f.getName(),f.length()}); return c; } catch(FileNotFoundException e) { return null; }
    }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String s,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String s,String[] a) { throw new UnsupportedOperationException(); }
}
