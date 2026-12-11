package com.nexodb.android;

import android.net.Uri;
import android.provider.OpenableColumns;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import com.nexodb.util.SqlFiles;
import com.nexodb.db.SqlTransferControl;

final class MobileDocuments {
    private static final int EDITABLE_BYTES = 2_000_000;
    private static final long MAX_FILE_BYTES = 512L * 1024 * 1024;
    private record Document(Path path, SqlFiles.Large preview) {}
    private final MainActivity activity;
    private final Map<String,Document> files=new HashMap<>();
    MobileDocuments(MainActivity activity){this.activity=activity;}

    JSONObject open(boolean previewSql, SqlTransferControl control) throws Exception {
        Uri uri = activity.chooseDocument(false, "", "*/*");
        String name = "archivo";
        try (var cursor = activity.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
        }
        Path path = Files.createTempFile(activity.getCacheDir().toPath(), "import-", ".data");
        boolean retained = false;
        try {
            long bytes = 0;
            try (InputStream input = activity.getContentResolver().openInputStream(uri);
                 OutputStream output = Files.newOutputStream(path)) {
                if (input == null) throw new IOException("No se pudo abrir el archivo.");
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    control.check();
                    bytes += count;
                    if (bytes > MAX_FILE_BYTES) throw new IOException("El archivo supera 512 MiB. Divídelo en varios archivos.");
                    output.write(buffer, 0, count);
                }
            }
            control.check();
            String id = UUID.randomUUID().toString();
            var result = new JSONObject().put("handle", id).put("name", name).put("bytes", bytes);
            SqlFiles.Large preview = null;
            if (previewSql) {
                var opened = SqlFiles.open(path, EDITABLE_BYTES);
                if (opened instanceof SqlFiles.Loaded loaded) {
                    // The editor owns the text and no longer needs the cached file.
                    result.remove("handle");
                    return result.put("text", loaded.text());
                }
                preview = (SqlFiles.Large) opened;
                result.put("pages", preview.pages());
            }
            files.put(id, new Document(path, preview));
            retained = true;
            return result;
        } finally {
            if (!retained) Files.deleteIfExists(path);
        }
    }

    JSONObject page(String id, long index) throws Exception {
        var preview = document(id).preview();
        if (preview == null) throw new IllegalArgumentException("El archivo no tiene una vista paginada.");
        var page = preview.readPage(index);
        return new JSONObject().put("text", page.text()).put("start", page.start()).put("end", page.end());
    }

    Path file(String id){return document(id).path();}
    private Document document(String id){
        Document document=files.get(id);
        if(document==null)throw new IllegalArgumentException("Vuelve a seleccionar el archivo.");
        return document;
    }
    void release(String id) throws IOException {
        Document document=files.get(id);
        if(document!=null){
            Files.deleteIfExists(document.path());
            files.remove(id);
        }
    }
    void close(){for(Document document:files.values())try{Files.deleteIfExists(document.path());}catch(IOException ignored){}files.clear();}
    void export(String text,String name)throws Exception{Uri uri=activity.chooseDocument(true,name,"text/plain");try(OutputStream output=activity.getContentResolver().openOutputStream(uri,"wt")){output.write(text.getBytes(StandardCharsets.UTF_8));}}
    void export(Path path,String name)throws Exception{Uri uri=activity.chooseDocument(true,name,"application/octet-stream");try(InputStream input=Files.newInputStream(path);OutputStream output=activity.getContentResolver().openOutputStream(uri,"wt")){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)output.write(buffer,0,n);}finally{Files.deleteIfExists(path);}}
}
