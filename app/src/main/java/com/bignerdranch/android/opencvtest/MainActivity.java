package com.bignerdranch.android.opencvtest;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.Image;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.OutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.camera.view.PreviewView;
import androidx.core.content.FileProvider;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.Arrays;
import java.util.Comparator;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

public class MainActivity extends AppCompatActivity {

    private PreviewView viewFinder; // 预览视图，用于显示相机画面
    private VideoCapture<Recorder> videoCapture; // VideoCapture用例，用于视频录制
    private Recording recording; // 当前的录制会话
    private TextView movementText; // 显示运动检测结果的文本视图
    private ExecutorService cameraExecutor; // 用于执行相机相关任务的线程池

    private static final String TAG = "CameraXApp"; // 日志标签
    private static final int REQUEST_CODE_PERMISSIONS = 10; // 权限请求码
    private static final String FILENAME_FORMAT = "yyyy-MM-dd-HH-mm-ss-SSS"; // 文件名格式

    private Mat previousGrayMat = null; // 存储上一帧灰度图像的 Mat 对象
    private static final int MOVEMENT_THRESHOLD = 5000; // 运动检测阈值
    private final Handler handler = new Handler(); // 用于在主线程中更新 UI
    private boolean isFirstFrame = true; // 标志是否是第一帧
    private int warmupFrames = 5; // 预热帧数，用于稳定检测

    private long recordingStartTime; // 录像开始时间
    private long currentTime;
    private long elapsedTime;

    // 添加按钮相关变量
    private Button btnStartStop;
    private boolean isDetectionEnabled = false; // 控制运动检测是否启用
    private ImageView albumIcon;
    private int detectionCount = 0; // 检测计数器
    private long lastDetectionTime; // 上次检测时间

    private Mat backgroundModel = null; // 存储背景模型的 Mat 对象
    private static final int BACKGROUND_UPDATE_FRAMES = 30; // 背景更新间隔帧数
    private int frameCount = 0; // 帧计数

    static {
        // 加载 OpenCV 库
        if (!OpenCVLoader.initDebug()) {
            Log.d("OpenCV", "OpenCV not loaded");
        } else {
            Log.d("OpenCV", "OpenCV loaded");
        }
    }

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 初始化视图
        viewFinder = findViewById(R.id.viewFinder);
        movementText = findViewById(R.id.movementText);
        movementText.setVisibility(View.GONE); // 初始化时隐藏文本视图
        btnStartStop = findViewById(R.id.btn_start_stop); // 添加按钮
        albumIcon = findViewById(R.id.album_icon); // 初始化相册图标

        // 设置按钮点击事件
        btnStartStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isDetectionEnabled) {
                    stopDetection();
                    btnStartStop.setText("开始检测");
                } else {
                    startDetection();
                    btnStartStop.setText("停止检测");
                }
            }
        });

        // 设置相册图标点击事件
        albumIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRecordedVideos();
            }
        });

    }

    private void showRecordedVideos() {
        // 创建自定义文件夹
        File customFolder = createCustomFolder();

        // 检查文件夹是否存在
        if (!customFolder.exists()) {
            Toast.makeText(this, "没有找到录像文件", Toast.LENGTH_SHORT).show();
            return;
        }

        // 获取文件夹中的所有文件
        File[] videoFiles = customFolder.listFiles((dir, name) -> name.endsWith(".mp4"));

        if (videoFiles == null || videoFiles.length == 0) {
            Toast.makeText(this, "没有找到录像文件", Toast.LENGTH_SHORT).show();
            return;
        }

        // 显示文件列表
        showVideoList(videoFiles);
    }

    private void showVideoList(File[] videoFiles) {
        // 创建一个 AlertDialog 来显示文件列表
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        String[] fileNames = new String[videoFiles.length];
        for (int i = 0; i < videoFiles.length; i++) {
            fileNames[i] = videoFiles[i].getName();
        }

        builder.setTitle("录像列表")
                .setItems(fileNames, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        // 点击文件后播放视频
                        File selectedFile = videoFiles[which];
                        playVideo(selectedFile);
                    }
                })
                .show();
    }

    private void playVideo(File videoFile) {
        // 创建一个 Intent 来播放视频
        Intent intent = new Intent(Intent.ACTION_VIEW);

        // 使用 FileProvider 获取内容 URI
        Uri videoUri = FileProvider.getUriForFile(
                this,
                "com.example.motiondetection.fileprovider", // 替换为你的应用包名
                videoFile
        );

        intent.setDataAndType(videoUri, "video/mp4");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); // 授予读取权限

        // 检查是否有应用可以处理这个 Intent
        if (intent.resolveActivity(getPackageManager()) != null) {
            startActivity(intent);
        } else {
            Toast.makeText(this, "没有找到播放视频的应用", Toast.LENGTH_SHORT).show();
        }

    }

    private void startDetection() {
        isDetectionEnabled = true;
        // 如果相机未启动，启动相机
        if (videoCapture == null) {
            // 检查权限
            if (allPermissionsGranted()) {
                startCamera(); // 如果权限已授予，启动相机
            } else {
                ActivityCompat.requestPermissions(this, getRequiredPermissions(), REQUEST_CODE_PERMISSIONS); // 请求权限
            }
            // 创建线程池，用于执行相机相关任务
            cameraExecutor = Executors.newSingleThreadExecutor();
        }
    }

    private void stopDetection() {
        isDetectionEnabled = false;
        // 停止录像
        if (recording != null) {
            recording.stop();
            recording = null;
        }
        // 重置相关变量
        isFirstFrame = true;
        warmupFrames = 5;
    }

    /**
     * 创建自定义文件夹
     * @return 自定义文件夹的路径
     */
    private File createCustomFolder() {
        File customFolder = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "CustomCameraVideos"
        );
        if (!customFolder.exists()) {
            customFolder.mkdirs(); // 创建文件夹
        }
        return customFolder;
    }

    /**
     * 保存录像文件前检查文件数量并删除多余的文件
     * @param customFolder 自定义文件夹
     */
    private void checkAndDeleteExtraFiles(File customFolder) {
        final int MAX_FILES = 3; // 设置最大文件数量
        File[] videoFiles = customFolder.listFiles((dir, name) -> name.endsWith(".mp4"));

        if (videoFiles != null && videoFiles.length >= MAX_FILES) {
            // 按创建时间排序，最早的文件在前
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Arrays.sort(videoFiles, Comparator.comparingLong(File::lastModified));
            }
            // 删除多余的文件
            for (int i = 0; i < videoFiles.length - MAX_FILES + 1; i++) {
                videoFiles[i].delete();
            }
        }
    }

    /**
     * 启动相机并设置预览和图像分析
     */
    private void startCamera() {
        // 获取相机提供者
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);

        cameraProviderFuture.addListener(() -> {
            try {
                // 获取相机提供者实例
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();

                // 构建预览用例
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(viewFinder.getSurfaceProvider());

                // 构建图像分析用例
                ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST) // 设置缓冲策略
                        .build();
                // 设置图像分析器
                imageAnalysis.setAnalyzer(cameraExecutor, new ImageAnalysis.Analyzer() {
                    @Override
                    @ExperimentalGetImage
                    public void analyze(@NonNull ImageProxy imageProxy) {
                        // 获取图像
                        Image mediaImage = imageProxy.getImage();
                        if (mediaImage != null) {
                            // 将 YUV 图像转换为 RGB Bitmap
                            Bitmap bitmap = ImageUtils.yuvToRgb(mediaImage);
                            if (bitmap != null) {
                                // 将 Bitmap 转换为 OpenCV 的 Mat 对象
                                Mat mat = new Mat();
                                Utils.bitmapToMat(bitmap, mat);
                                // 转换为灰度图像
                                Imgproc.cvtColor(mat, mat, Imgproc.COLOR_RGBA2GRAY);

                                if (isFirstFrame) {
                                    // 如果是第一帧，初始化 previousGrayMat
                                    previousGrayMat = mat.clone();
                                    isFirstFrame = false;
                                } else {
                                    if (warmupFrames > 0) {
                                        // 预热阶段，更新 previousGrayMat
                                        warmupFrames--;
                                        previousGrayMat.release();
                                        previousGrayMat = mat.clone();
                                    } else{
                                        // 计算帧差
                                        Mat diff = new Mat();
                                        Core.absdiff(previousGrayMat, mat, diff);
                                        // 应用阈值处理
                                        Imgproc.threshold(diff, diff, 25, 255, Imgproc.THRESH_BINARY);

                                        // 计算非零像素数量
                                        int nonZeroPixels = Core.countNonZero(diff);
                                        if (nonZeroPixels > MOVEMENT_THRESHOLD && isDetectionEnabled) {

                                            //检查距离上次录屏结束是否超过1h，是则重置录制视频次数
                                            long currentTime = System.currentTimeMillis();
                                            if((currentTime - lastDetectionTime) > 3600000){
                                                detectionCount = 0;
                                                Log.d(TAG, "reset detectionCount");
                                            } // 3600000毫秒 = 1小时

                                            // 检查是否可以进行检测和录屏
                                            if (detectionCount < 2) {
                                                // 设置/更新录像开始时间
                                                recordingStartTime = System.currentTimeMillis();
                                                showMovementDetected();
                                                // 如果非零像素超过阈值，显示运动检测结果
                                                Log.d(TAG, "start showMovementDetected");
                                                if(recording == null){
                                                    captureVideo();
                                                }
                                            }
                                        }
                                        // 释放 Mat 对象
                                        diff.release();
                                        previousGrayMat.release();
                                    }
                                    // 更新 previousGrayMat
                                    previousGrayMat = mat.clone();
                                }
                                // 回收资源
                                bitmap.recycle();
                                mat.release();
                            }
                        }
                        // 关闭图像代理
                        imageProxy.close();
                    }
                });

                // 创建Recorder，设置视频质量
                Recorder recorder = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
                        .build();
                // 创建VideoCapture用例
                videoCapture = VideoCapture.withOutput(recorder);

                // 选择后置摄像头
                CameraSelector cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA;

                try {
                    // 解绑之前的所有用例
                    cameraProvider.unbindAll();

                    // 绑定新的用例到相机生命周期
                    cameraProvider.bindToLifecycle(
                            this,
                            cameraSelector,
                            videoCapture,
                            imageAnalysis);

                } catch (Exception e) {
                    Log.e(TAG, "Binding failed", e); // 捕获并记录绑定错误
                }

            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error during camera setup", e); // 捕获并记录相机设置错误
            }
        }, ContextCompat.getMainExecutor(this));
    }

    /**
     * 捕获视频
     */
    public void captureVideo() {
        Log.d(TAG, "start captureVideo");
        if (videoCapture == null) {
            return; // 如果VideoCapture未初始化，直接返回
        }

        if (recording != null) {
            // 如果正在录制，停止当前录制会话
            recording.stop();
            recording = null;
            return;
        }

        // 创建自定义文件夹
        File customFolder = createCustomFolder();
        if (!customFolder.exists()) {
            Log.e(TAG, "Failed to create custom folder");
            return;
        }

        // 检查并删除多余的文件
        checkAndDeleteExtraFiles(customFolder);

        // 创建文件名
        String name = new SimpleDateFormat(FILENAME_FORMAT, Locale.US)
                .format(System.currentTimeMillis());
        File videoFile = new File(customFolder, name + ".mp4");
        // 创建输出选项
        OutputOptions outputOptions = new FileOutputOptions.Builder(videoFile).build();

        // 定义视频录制事件处理逻辑
        androidx.core.util.Consumer<VideoRecordEvent> videoRecordEventConsumer = new androidx.core.util.Consumer<VideoRecordEvent>() {
            @Override
            public void accept(VideoRecordEvent recordEvent) {
                handleVideoRecordEvent(recordEvent); // 处理视频录制事件
            }
        };

        // 检查音频录制权限
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        // 准备录制并启用音频
        recording = videoCapture.getOutput()
                .prepareRecording((Context) this, (FileOutputOptions) outputOptions)
                .withAudioEnabled()
                .start(ContextCompat.getMainExecutor(this), videoRecordEventConsumer);

        // 启动一个线程来持续检测运动状态
        new Thread(() -> {
            while (recording != null) {
                try {
                    Thread.sleep(1000); // 每秒检查一次
                    // 检查是否已经录制了至少5秒且没有运动
                    currentTime = System.currentTimeMillis();
                    elapsedTime = currentTime - recordingStartTime;
                    if (elapsedTime >= 5000) {
                        runOnUiThread(() -> {
                            if (recording != null) {
                                recording.stop(); // 停止录像
                                recording = null;
                                // 更新上一次录屏时间并更新录屏次数
                                lastDetectionTime = currentTime;
                                detectionCount++;
                            }
                        });
                    }
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
            }
        }).start();

    }

    /**
     * 显示运动检测结果
     */
    private void showMovementDetected() {
        Log.d(TAG, "start showMovementDetected");
        handler.post(() -> {
            // 创建并显示一个对话框
            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("检测到运动！");
            builder.setMessage("+5s！");
            AlertDialog dialog = builder.create();
            dialog.show();

            // 2秒后自动关闭对话框
            handler.postDelayed(() -> {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            }, 2000);
        });
    }

    private String[] getRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13 及以上
            return new String[]{
                    Manifest.permission.CAMERA, // 相机权限
                    Manifest.permission.RECORD_AUDIO, // 音频录制权限
            };
        } else {
            // 低于 Android 13
            return new String[]{
                    Manifest.permission.CAMERA, // 相机权限
                    Manifest.permission.RECORD_AUDIO, // 音频录制权限
                    Manifest.permission.WRITE_EXTERNAL_STORAGE // 写入外部存储权限
            };
        }
    }

    private boolean allPermissionsGranted() {
        for (String permission : getRequiredPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                return false; // 如果有任何权限未授予，返回 false
            }
        }
        return true;
    }

    private void handleVideoRecordEvent(VideoRecordEvent event) {
        if (event instanceof VideoRecordEvent.Start) {
            // 如果是开始录制事件
            runOnUiThread(new Runnable() {
                @Override
                public void run() {

                }
            });
        } else if (event instanceof VideoRecordEvent.Finalize) {
            // 如果是录制完成事件
            VideoRecordEvent.Finalize finalizeEvent = (VideoRecordEvent.Finalize) event;
            if (!finalizeEvent.hasError()) {
                // 如果没有错误，显示成功消息
                String msg = "Video capture succeeded: " + finalizeEvent.getOutputResults().getOutputUri();
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                Log.d(TAG, msg);
            } else {
                // 如果有错误，记录错误日志
                Log.e(TAG, "Video capture ends with error: " + finalizeEvent.getError());
            }
            // 执行相应动作
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Log.d(TAG, "end captureVideo");
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
//                startCamera(); // 如果权限已授予，启动相机
            } else {
                Toast.makeText(this, "Permissions not granted by the user.", Toast.LENGTH_SHORT).show();
                finish(); // 如果权限未授予，显示提示并关闭活动
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraExecutor.shutdown(); // 关闭线程池
        if (previousGrayMat != null) previousGrayMat.release(); // 释放 Mat 对象
        if (recording != null) {
            recording.close();
            recording = null;
        }
    }
}