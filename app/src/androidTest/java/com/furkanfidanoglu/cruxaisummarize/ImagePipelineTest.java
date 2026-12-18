package com.furkanfidanoglu.cruxaisummarize;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;

import androidx.exifinterface.media.ExifInterface;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Device checks for the EXIF, sampling and compression pipeline using synthetic images. */
@RunWith(AndroidJUnit4.class)
public class ImagePipelineTest {
    private Context context;
    private File directory;

    @Before public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        directory = SyntheticAttachmentProvider.directory(context);
    }

    @After public void tearDown() {
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
    }

    @Test public void exifRotationSwapsTheOutputDimensions() throws Exception {
        String id = "rotated.jpg";
        writeImage(id, 400, 200, ExifInterface.ORIENTATION_ROTATE_90, 4);
        int[] output = process(id);
        assertNotNull(output);
        assertTrue("Rotated image must be portrait: " + output[0] + "x" + output[1],
                output[0] < output[1]);
        assertTrue(Math.abs(output[0] - 200) <= 2 && Math.abs(output[1] - 400) <= 2);
    }

    @Test public void normalImageKeepsItsOrientation() throws Exception {
        String id = "normal.jpg";
        writeImage(id, 400, 200, ExifInterface.ORIENTATION_NORMAL, 4);
        int[] output = process(id);
        assertNotNull(output);
        assertTrue(output[0] > output[1]);
        assertTrue(Math.abs(output[0] - 400) <= 2 && Math.abs(output[1] - 200) <= 2);
    }

    @Test public void largeImageIsSampledToTheLongEdgeCeilingWithoutUpscaling() throws Exception {
        writeImage("wide.jpg", 3000, 1000, ExifInterface.ORIENTATION_NORMAL, 8);
        writeImage("tiny.jpg", 100, 50, ExifInterface.ORIENTATION_NORMAL, 2);

        int[] wide = process("wide.jpg");
        int[] tiny = process("tiny.jpg");
        assertNotNull(wide);
        assertNotNull(tiny);
        assertTrue("Long edge must be capped at 2048: " + wide[0], wide[0] <= 2048);
        assertTrue("The cap must actually reduce a 3000 px source", wide[0] >= 2040);
        assertTrue("Aspect ratio must survive scaling", Math.abs(wide[1] - wide[0] / 3) <= 2);
        assertTrue("Small images must not be enlarged", tiny[0] == 100 && tiny[1] == 50);
    }

    @Test public void corruptAndEmptyImagesReturnNull() throws Exception {
        write("broken.jpg", "this is not a jpeg");
        write("empty.jpg", "");
        assertNull(ImageUtil.processImage(context, uri("broken.jpg")));
        assertNull(ImageUtil.processImage(context, uri("empty.jpg")));
    }

    @Test public void repeatedProcessingKeepsTextPixelsAndDoesNotFail() throws Exception {
        writeImage("document.jpg", 2400, 1600, ExifInterface.ORIENTATION_NORMAL, 24);
        byte[] first = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] output = ImageUtil.processImage(context, uri("document.jpg"));
            assertNotNull("Attempt " + attempt + " must decode", output);
            if (first == null) first = output;
        }
        Bitmap decoded = BitmapFactory.decodeByteArray(first, 0, first.length);
        assertNotNull(decoded);
        int dark = 0;
        int sampled = 0;
        for (int y = 0; y < decoded.getHeight(); y += 4) {
            for (int x = 0; x < decoded.getWidth(); x += 4) {
                int color = decoded.getPixel(x, y);
                int luminance = (Color.red(color) + Color.green(color) + Color.blue(color)) / 3;
                if (luminance < 100) dark++;
                sampled++;
            }
        }
        assertTrue("Compressed document must retain dark text pixels", dark > sampled / 100);
        assertTrue(first.length > 10_000);
        Bitmap original = BitmapFactory.decodeFile(new File(directory, "document.jpg").getPath());
        Bitmap reference = Bitmap.createScaledBitmap(original, decoded.getWidth(), decoded.getHeight(), true);
        int ink = 0, retained = 0;
        for (int y = 0; y < 480; y++) for (int x = 0; x < 480; x++) {
            if (Color.red(reference.getPixel(x,y)) < 80) {
                ink++;
                if (Color.red(decoded.getPixel(x,y)) < 128) retained++;
            }
        }
        assertTrue(ink > 1000 && retained * 100 > 95 * ink);
        android.util.Log.i("CruxMeasure","jpeg bytes=" + new File(directory,"document.jpg").length()
                + " output=" + first.length + " ink=" + retained + "/" + ink);
        reference.recycle();
        original.recycle();
        decoded.recycle();
    }

    @Test public void asymmetricOrientationAndBounds() throws Exception {
        for (int orientation = 1; orientation <= 8; orientation++) {
            writeImage("direction.jpg", 500, 250, orientation, 16);
            byte[] bytes = ImageUtil.processImage(context, uri("direction.jpg"));
            assertNotNull(bytes);
            Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            assertTrue(image.getWidth() == (orientation >= 5 ? 250 : 500));
            int x = orientation == 2 || orientation == 3 || orientation == 6 || orientation == 7
                    ? image.getWidth() - 8 : 8;
            int y = orientation == 3 || orientation == 4 || orientation == 7 || orientation == 8
                    ? image.getHeight() - 8 : 8;
            assertTrue(Color.red(image.getPixel(x, y)) < 60);
            image.recycle();
        }
        for (int width : new int[]{2400, 200}) {
            writeImage("tall.jpg", width, 2400, 1, 20);
            int[] bounds = process("tall.jpg");
            assertTrue(bounds[1] == 2048 && bounds[0] <= 2048);
        }
    }

    @Test public void sampleWorkingMemory() throws Throwable {
        writeImage("measure.jpg", 3000, 2000, ExifInterface.ORIENTATION_NORMAL, 24);
        for (int run = 0; run < 5; run++) {
            long started = android.os.SystemClock.elapsedRealtimeNanos();
            byte[] prepared = ImageUtil.processImage(context, uri("measure.jpg"));
            long preparedAt = android.os.SystemClock.elapsedRealtimeNanos();
            assertNotNull(prepared);
            Bitmap decoded = BitmapFactory.decodeByteArray(prepared, 0, prepared.length);
            long decodedAt = android.os.SystemClock.elapsedRealtimeNanos();
            assertNotNull(decoded);
            android.util.Log.i("CruxMeasure", String.format(java.util.Locale.ROOT,
                    "jpegPipeline densityDpi=%d run=%d output=%dx%d prepareMs=%.1f decodeMs=%.1f",
                    context.getResources().getDisplayMetrics().densityDpi, run + 1,
                    decoded.getWidth(), decoded.getHeight(),
                    (preparedAt - started) / 1e6, (decodedAt - preparedAt) / 1e6));
            decoded.recycle();
        }
        measure("measure.jpg", () -> assertNotNull(ImageUtil.processImage(context, uri("measure.jpg"))));
        StringBuilder rows = new StringBuilder();
        StringBuilder paragraphs = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            rows.append("Synthetic,123,456,789,100,200,300,400,500,600\n");
            paragraphs.append("<w:p><w:r><w:t>Synthetic ").append(i).append("</w:t></w:r></w:p>");
        }
        write("measure.csv", rows.toString());
        measure("measure.csv", () -> parse("measure.csv", "CSV"));
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
                new FileOutputStream(new File(directory, "measure.docx")))) {
            entry(zip, "[Content_Types].xml", "<Types xmlns='http://schemas.openxmlformats.org/package/2006/content-types'>"
                    + "<Default Extension='rels' ContentType='application/vnd.openxmlformats-package.relationships+xml'/>"
                    + "<Override PartName='/word/document.xml' ContentType='application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'/></Types>");
            entry(zip, "_rels/.rels", "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>"
                    + "<Relationship Id='rId1' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument' Target='word/document.xml'/></Relationships>");
            entry(zip, "word/document.xml", "<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"
                    + paragraphs + "</w:body></w:document>");
        }
        measure("measure.docx", () -> parse("measure.docx", "DOCX"));
    }

    private static void entry(java.util.zip.ZipOutputStream zip, String name, String data) throws Exception {
        zip.putNextEntry(new java.util.zip.ZipEntry(name));
        zip.write(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private void parse(String name, String type) throws Exception {
        assertTrue(com.furkanfidanoglu.cruxaisummarize.util.helpers.DocumentText.extract(
                new File(directory, name),
                com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat.valueOf(type),
                java.util.Locale.US).contains("Synthetic"));
    }

    private static long used() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory() + android.os.Debug.getNativeHeapAllocatedSize();
    }

    private void measure(String name, org.junit.function.ThrowingRunnable work) throws Throwable {
        long baseline = used();
        java.util.concurrent.atomic.AtomicLong peak = new java.util.concurrent.atomic.AtomicLong(baseline);
        Thread sampler = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                peak.accumulateAndGet(used(), Math::max);
                android.os.SystemClock.sleep(5);
            }
        });
        sampler.start();
        try {
            work.run();
            peak.accumulateAndGet(used(), Math::max);
        } finally {
            sampler.interrupt();
            sampler.join();
        }
        android.util.Log.i("CruxMeasure", name + " bytes=" + new File(directory, name).length()
                + " baseline=" + baseline + " sampledPeak=" + peak.get());
    }

    private int[] process(String id) {
        byte[] output = ImageUtil.processImage(context, uri(id));
        if (output == null) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(output, 0, output.length, bounds);
        return new int[]{bounds.outWidth, bounds.outHeight};
    }

    private void writeImage(String id, int width, int height, int orientation, int textSize)
            throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        if ("direction.jpg".equals(id)) canvas.drawRect(0, 0, 18, 18, paint);
        paint.setTextSize(textSize * Math.max(1f, width / 1200f));
        for (int line = 0; line < 20; line++) {
            canvas.drawText("Synthetic document line " + line, 24,
                    48 + line * paint.getTextSize() * 1.4f, paint);
        }
        File file = new File(directory, id);
        try (FileOutputStream output = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 94, output);
        }
        bitmap.recycle();
        ExifInterface exif = new ExifInterface(file.getAbsolutePath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation));
        exif.saveAttributes();
    }

    private void write(String id, String content) throws Exception {
        try (FileOutputStream output = new FileOutputStream(new File(directory, id))) {
            output.write(content.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
    }

    private Uri uri(String id) {
        return SyntheticAttachmentProvider.fileUri(id, id, null);
    }
}
