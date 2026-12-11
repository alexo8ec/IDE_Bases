package com.nexodb.util;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.*;
import java.util.*;

/** SQL documents are independent UTF-8 files, never executed by the file operations. */
public final class SqlFiles {
    public static final int MAX_BYTES=16*1024*1024;
    private static final int PAGE_BYTES = 32 * 1024;
    public sealed interface Opened permits Loaded, Large { }
    public record Loaded(Path path,String text,String diskHash) implements Opened {}
    public record Page(String text, long start, long end) {}
    public record Large(Path path, long bytes, FileTime modified, Charset charset, int bomBytes) implements Opened {
        public long pages() {
            return (bytes - bomBytes - 1) / PAGE_BYTES + 1;
        }

        public Page readPage(long index) throws IOException {
            if (index < 0 || index >= pages()) throw new IllegalArgumentException("Índice de página fuera de rango.");
            requireUnchanged();
            Page page;
            try (var file = new RandomAccessFile(path.toFile(), "r")) {
                long start = boundary(file, bomBytes + index * PAGE_BYTES);
                long end = index == pages() - 1 ? bytes : boundary(file, bomBytes + (index + 1) * PAGE_BYTES);
                byte[] data = new byte[(int) (end - start)];
                file.seek(start);
                file.readFully(data);
                page = new Page(charset.newDecoder().decode(ByteBuffer.wrap(data)).toString(), start, end);
            }
            requireUnchanged();
            return page;
        }

        // Move an interior page boundary back to the start of a full character.
        private long boundary(RandomAccessFile file, long offset) throws IOException {
            if (offset == bomBytes) return offset;
            if (charset.equals(StandardCharsets.UTF_8)) {
                for (int i = 0; i < 3; i++, offset--) {
                    file.seek(offset);
                    if ((file.readUnsignedByte() & 0xc0) != 0x80) return offset;
                }
                return offset;
            }
            file.seek(offset - 2);
            int preceding = file.readUnsignedShort();
            if (charset.equals(StandardCharsets.UTF_16LE)) preceding = Character.reverseBytes((char) preceding);
            return Character.isHighSurrogate((char) preceding) ? offset - 2 : offset;
        }

        private void requireUnchanged() throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (attributes.size() != bytes || !attributes.lastModifiedTime().equals(modified)) {
                throw new IOException(I18n.tr("El archivo cambió durante la lectura. Ábrelo de nuevo."));
            }
        }
    }

    private record Encoding(Charset charset, int bomBytes) {}
    private SqlFiles(){}
    public static String hash(String text){return hash(text.getBytes(StandardCharsets.UTF_8));}
    public static String hash(byte[] data){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}catch(NoSuchAlgorithmException error){throw new AssertionError(error);}}
    public static Loaded read(Path source)throws IOException{
        if (open(source) instanceof Loaded loaded) return loaded;
        throw new IOException("El editor admite archivos SQL de hasta 16 MB. Para restaurar archivos grandes utiliza Importar SQL.");
    }

    public static Opened open(Path source) throws IOException {
        return open(source, MAX_BYTES);
    }

    public static Opened open(Path source, int editableBytes) throws IOException {
        if (editableBytes < 1 || editableBytes > MAX_BYTES) throw new IllegalArgumentException("Invalid SQL editor size");
        Path path = source.toRealPath();
        var attributes = Files.readAttributes(path, BasicFileAttributes.class);
        if (!attributes.isRegularFile()) throw new IOException(I18n.tr("Selecciona un archivo SQL."));
        try (InputStream input = Files.newInputStream(path)) {
            if (attributes.size() > editableBytes) return large(path, attributes, input.readNBytes(3));
            byte[] bytes = input.readNBytes(editableBytes + 1);
            if (bytes.length > editableBytes) return large(path, Files.readAttributes(path, BasicFileAttributes.class), bytes);
            var encoding = encoding(bytes);
            int offset = encoding.bomBytes();
            String text = encoding.charset().newDecoder().decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
            return new Loaded(path, text, hash(bytes));
        }
    }

    private static Large large(Path path, BasicFileAttributes attributes, byte[] prefix) {
        var encoding = encoding(prefix);
        return new Large(path, attributes.size(), attributes.lastModifiedTime(), encoding.charset(), encoding.bomBytes());
    }

    /** Consumes only the BOM, leaving the original bytes available to an enclosing digest stream. */
    public static BufferedReader decodedReader(InputStream input) throws IOException {
        var bytes = new PushbackInputStream(input, 3);
        byte[] prefix = bytes.readNBytes(3);
        var encoding = encoding(prefix);
        int offset = encoding.bomBytes();
        bytes.unread(prefix, offset, prefix.length - offset);
        return new BufferedReader(new InputStreamReader(bytes, encoding.charset().newDecoder()));
    }

    private static Encoding encoding(byte[] bytes) {
        if (bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb && bytes[2] == (byte) 0xbf)
            return new Encoding(StandardCharsets.UTF_8, 3);
        if (bytes.length >= 2 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe)
            return new Encoding(StandardCharsets.UTF_16LE, 2);
        if (bytes.length >= 2 && bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff)
            return new Encoding(StandardCharsets.UTF_16BE, 2);
        return new Encoding(StandardCharsets.UTF_8, 0);
    }
    public static Path withExtension(Path path){return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql")?path:path.resolveSibling(path.getFileName()+".sql");}
    public static String diskHash(Path path)throws IOException{try{MessageDigest digest=MessageDigest.getInstance("SHA-256");try(InputStream input=Files.newInputStream(path)){byte[] block=new byte[65536];int count;while((count=input.read(block))!=-1)digest.update(block,0,count);}return HexFormat.of().formatHex(digest.digest());}catch(NoSuchAlgorithmException error){throw new AssertionError(error);}}
    public static String write(Path path,String text)throws IOException{
        return writeBytes(path, text.getBytes(StandardCharsets.UTF_8));
    }

    public static String writeBytes(Path path, byte[] bytes) throws IOException {
        path=path.toAbsolutePath();if(bytes.length>MAX_BYTES)throw new IOException("El archivo SQL supera 16 MB.");
        Path temp=Files.createTempFile(path.getParent(),".nexodb-sql-",".tmp");
        try{Files.write(temp,bytes);try{Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException error){Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);}return hash(bytes);}finally{Files.deleteIfExists(temp);}
    }
}
