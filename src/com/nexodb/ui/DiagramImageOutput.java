package com.nexodb.ui;

import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;

import static com.nexodb.util.I18n.tr;

/** Finishes encoding in the destination directory before publishing an image. */
final class DiagramImageOutput {
    private DiagramImageOutput() {}

    @FunctionalInterface
    interface Encoder {
        void encode(Path stagingFile) throws IOException;
    }

    static void write(Path target, String format, BufferedImage image, BooleanSupplier cancelled) throws IOException {
        publish(target, cancelled, file -> {
            if ("pdf".equals(format)) writeDiagramPdf(image, file);
            else if (!ImageIO.write(image, format, file.toFile())) {
                throw new IOException(tr("No se encontró un codificador para el formato seleccionado."));
            }
        });
    }

    static void publish(Path target, BooleanSupplier cancelled, Encoder encoder) throws IOException {
        Path destination = target.toAbsolutePath().normalize();
        Path parent = destination.getParent();
        if (parent == null) throw new IOException(tr("Selecciona un archivo de destino."));
        checkCancelled(cancelled);
        Path temporary = Files.createTempFile(parent, ".adisdb-er-", ".tmp");
        try {
            encoder.encode(temporary);
            checkCancelled(cancelled);
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unavailable) {
                try { Files.move(temporary, destination); }
                catch (FileAlreadyExistsException exists) {
                    throw new IOException(tr("El destino requiere un reemplazo atómico para conservar el archivo anterior."), exists);
                }
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) throw new CancellationException();
    }

    /** Writes one-page, self-contained PDF with the same diagram bitmap. */
    private static void writeDiagramPdf(BufferedImage source, Path path) throws IOException {
        var jpeg = new ByteArrayOutputStream();
        if (!ImageIO.write(source, "jpg", jpeg)) throw new IOException(tr("No se pudo codificar la imagen para PDF."));
        byte[] bytes = jpeg.toByteArray();
        int pageWidth = 792, pageHeight = 540;
        double scale = Math.min((pageWidth - 24d) / source.getWidth(), (pageHeight - 24d) / source.getHeight());
        double drawWidth = source.getWidth() * scale, drawHeight = source.getHeight() * scale;
        double x = (pageWidth - drawWidth) / 2, y = (pageHeight - drawHeight) / 2;
        long[] offsets = new long[6];
        try (var output = new BufferedOutputStream(Files.newOutputStream(path))) {
            var stream = new PdfCounter(output);
            stream.text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
            pdfObject(stream, offsets, 1, "<< /Type /Catalog /Pages 2 0 R >>");
            pdfObject(stream, offsets, 2, "<< /Type /Pages /Count 1 /Kids [3 0 R] >>");
            pdfObject(stream, offsets, 3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + pageWidth + " " + pageHeight
                    + "] /Resources << /XObject << /Im0 4 0 R >> >> /Contents 5 0 R >>");
            offsets[4] = stream.count;
            stream.text("4 0 obj\n<< /Type /XObject /Subtype /Image /Width " + source.getWidth()
                    + " /Height " + source.getHeight() + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length "
                    + bytes.length + " >>\nstream\n");
            stream.write(bytes);
            stream.text("\nendstream\nendobj\n");
            String content = "q " + drawWidth + " 0 0 " + drawHeight + " " + x + " " + y + " cm /Im0 Do Q\n";
            pdfObject(stream, offsets, 5, "<< /Length " + content.length() + " >>\nstream\n" + content + "endstream");
            long xref = stream.count;
            stream.text("xref\n0 6\n0000000000 65535 f \n");
            for (int object = 1; object < offsets.length; object++) {
                stream.text(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[object]));
            }
            stream.text("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        }
    }

    private static void pdfObject(PdfCounter stream, long[] offsets, int id, String content) throws IOException {
        offsets[id] = stream.count;
        stream.text(id + " 0 obj\n" + content + "\nendobj\n");
    }

    private static final class PdfCounter {
        private final OutputStream delegate;
        private long count;

        PdfCounter(OutputStream delegate) { this.delegate = delegate; }

        void text(String text) throws IOException { write(text.getBytes(StandardCharsets.ISO_8859_1)); }

        void write(byte[] bytes) throws IOException {
            delegate.write(bytes);
            count += bytes.length;
        }
    }
}
