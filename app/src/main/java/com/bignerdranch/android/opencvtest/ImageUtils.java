package com.bignerdranch.android.opencvtest;

import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.media.Image;
import android.util.Log;

import java.nio.ByteBuffer;

public class ImageUtils {

    public static Bitmap yuvToRgb(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int format = image.getFormat();

        if (format == ImageFormat.YUV_420_888) {
            byte[] data = NV21toJPEG(
                    YUV420toNV21(image),
                    width,
                    height
            );
            Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
            return bitmap;

        } else {
            Log.e("ImageUtils", "Unsupported image format: " + format);
            return null;
        }
    }


    private static byte[] YUV420toNV21(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int ySize = width * height;
        int uvSize = width * height / 4;

        byte[] nv21 = new byte[ySize + uvSize * 2];

        ByteBuffer yBuffer = image.getPlanes()[0].getBuffer(); // Y
        ByteBuffer uBuffer = image.getPlanes()[1].getBuffer(); // U
        ByteBuffer vBuffer = image.getPlanes()[2].getBuffer(); // V

        yBuffer.get(nv21, 0, ySize);

        byte[] u = new byte[uBuffer.remaining()];
        byte[] v = new byte[vBuffer.remaining()];

        uBuffer.get(u);
        vBuffer.get(v);

        int uvPixelStride = image.getPlanes()[1].getPixelStride(); // For devices that insert padding

        for (int i = 0; i < uvSize; i++) {
            nv21[ySize + i * 2] = v[i * uvPixelStride - uvPixelStride + 1];
            nv21[ySize + i * 2 + 1] = u[i * uvPixelStride - uvPixelStride + 1];
        }
        return nv21;
    }


    private static byte[] NV21toJPEG(byte[] nv21, int width, int height) {
        android.graphics.YuvImage yuvImage = new android.graphics.YuvImage(nv21, android.graphics.ImageFormat.NV21, width, height, null);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        yuvImage.compressToJpeg(new android.graphics.Rect(0, 0, width, height), 100, out);
        return out.toByteArray();
    }
}