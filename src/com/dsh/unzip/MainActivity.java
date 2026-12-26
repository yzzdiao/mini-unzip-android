/*
 * Copyright 2026 yzzdiao (Gatsbyzz)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * 迷你解压器 · 主界面与解压引擎。
 *
 * 功能：
 * 1. 支持 zip / rar / 7z 三种压缩格式（纯 Java 实现，无需本地 so 库）。
 * 2. 视频文件按扩展名识别，默认解压到系统相册目录 DCIM/Camera，并触发媒体扫描。
 * 3. 其他文件解压到 下载/DSH-Go/解压输出/<压缩包名>/。
 * 4. 支持从文件管理器「打开方式」直接接收外部 ACTION_VIEW 的 Uri 并自动解压。
 * 5. 同名文件自动加序号，避免覆盖；过滤路径穿越（Zip Slip）。
 *
 * 设计要点：
 * - 界面为纯代码构建的 iOS 风格（避免 XML 布局与 aapt 资源编译耦合）。
 * - 解压在后台线程执行，UI 更新通过 Handler 切回主线程。
 * - 未捕获异常（含子线程 Error）写入 crash.txt 便于定位，不静默闪退。
 * - 导航栏 / 状态栏配色与全屏适配通过反射调用，兼容老版 android.jar 编译。
 */
package com.dsh.unzip;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1001;
    private TextView status;
    private IOSSwitch videoToAlbum;
    private Handler handler = new Handler();
    private static final String[] VIDEO_EXT = {
        "mp4","mkv","avi","mov","webm","flv","wmv","m4v","ts","rmvb","rm","3gp","mpg","mpeg"
    };

    // ---- iOS 风格开关：绿色轨道 + 白色滑块，带滑动动画 ----
    /** iOS 风格开关控件：绿色轨道 + 白色滑块，点击时带 220ms 滑动动画。 */
    private static class IOSSwitch extends android.view.View {
        private boolean checked = true;
        private float pos = 1f;
        private android.animation.ValueAnimator anim;
        IOSSwitch(android.content.Context c) {
            super(c);
            setClickable(true);
        }
        public boolean isChecked() { return checked; }
        public void setChecked(boolean v) { checked = v; pos = v ? 1f : 0f; invalidate(); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            int w = getWidth(), h = getHeight();
            float r = h / 2f;
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(checked ? 0xFF34C759 : 0xFFE5E5EA);
            cv.drawRoundRect(new android.graphics.RectF(0, 0, w, h), r, r, p);
            float cx = r + pos * (w - 2 * r);
            p.setColor(0xFFFFFFFF);
            cv.drawCircle(cx, h / 2f, r - 3, p);
        }
        @Override public boolean performClick() {
            checked = !checked;
            float from = pos, to = checked ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(from, to);
            anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    pos = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.setDuration(220);
            anim.start();
            return super.performClick();
        }
        @Override protected void onMeasure(int wm, int hm) {
            setMeasuredDimension(android.view.View.MeasureSpec.getSize(wm),
                                 android.view.View.MeasureSpec.getSize(hm));
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final Thread.UncaughtExceptionHandler def = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                crashLog("CRASH in " + t.getName(), e);
                if (def != null) def.uncaughtException(t, e);
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        });
        fixSystemBars();
        buildUi();
        handleIncoming(getIntent());
    }

    // 状态栏、导航栏都配成与界面一致的浅灰，图标改深色，消除黑条
    /** 把状态栏、导航栏配成与界面一致的浅灰，图标改深色，消除顶部/底部黑条。 */
    private void fixSystemBars() {
        try {
            java.lang.reflect.Method setNav = android.view.Window.class
                    .getMethod("setNavigationBarColor", int.class);
            setNav.invoke(getWindow(), 0xFFF2F2F7);
            java.lang.reflect.Method setStatus = android.view.Window.class
                    .getMethod("setStatusBarColor", int.class);
            setStatus.invoke(getWindow(), 0xFFF2F2F7);
        } catch (Throwable ignore) {}
        try {
            android.view.View decor = getWindow().getDecorView();
            // LIGHT_NAVIGATION_BAR(0x10) | LIGHT_STATUS_BAR(0x2000)
            int flags = decor.getSystemUiVisibility() | 0x00000010 | 0x00002000;
            decor.setSystemUiVisibility(flags);
        } catch (Throwable ignore) {}
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    // 从「打开方式」点进来时，直接解压外部传入的文件
    /** 处理从文件管理器「打开方式」传入的 ACTION_VIEW 意图，直接开始解压。 */
    private void handleIncoming(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            handleUri(intent.getData());
        }
    }

    /** 把异常完整栈追加写入 /sdcard/Download/DSH-Go/crash.txt，方便真机排障。 */
    private void crashLog(String tag, Throwable e) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "DSH-Go");
            if (!dir.exists()) dir.mkdirs();
            java.io.PrintWriter pw = new java.io.PrintWriter(
                    new java.io.FileWriter(new File(dir, "crash.txt"), true));
            pw.println("=== " + tag + " @ " + new java.util.Date() + " ===");
            pw.println(e.toString());
            e.printStackTrace(pw);
            pw.println();
            pw.close();
        } catch (Throwable ignore) {}
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xFFFFFFFF);
        g.setCornerRadius(dp(14));
        c.setBackgroundDrawable(g);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    /** 纯代码构建 iOS 设置页风格界面：大标题、圆角卡片、蓝色主按钮、绿色开关。 */
    private void buildUi() {
        int P = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF2F2F7);
        root.setPadding(P, dp(16), P, P);

        // 大标题 (iOS Large Title)
        root.addView(label("解压器", 34, 0xFF1C1C1E, true));
        TextView sub = label("ZIP · RAR · 7Z", 14, 0xFF8E8E93, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.bottomMargin = dp(22);
        root.addView(sub, subLp);

        // 主按钮 (iOS 蓝)
        Button pick = new Button(this);
        pick.setText("选择压缩包");
        pick.setTextSize(17);
        pick.setTextColor(0xFFFFFFFF);
        pick.setTypeface(null, android.graphics.Typeface.BOLD);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFF007AFF);
        bg.setCornerRadius(dp(14));
        pick.setBackgroundDrawable(bg);
        pick.setPadding(0, dp(12), 0, dp(12));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-1, -2);
        btnLp.bottomMargin = dp(18);
        root.addView(pick, btnLp);
        pick.setOnClickListener(new android.view.View.OnClickListener() {
            public void onClick(android.view.View v) { openPicker(); }
        });

        // 开关卡片
        LinearLayout card1 = card();
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(label("视频解压到相册", 16, 0xFF1C1C1E, false));
        left.addView(label("存到 DCIM/Camera，其他文件进下载目录", 12, 0xFF8E8E93, false));
        videoToAlbum = new IOSSwitch(this);
        videoToAlbum.setChecked(true);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(videoToAlbum, new LinearLayout.LayoutParams(dp(51), dp(31)));
        card1.addView(row);
        LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(-1, -2);
        c1Lp.bottomMargin = dp(18);
        root.addView(card1, c1Lp);

        // 状态卡片
        LinearLayout card2 = card();
        card2.addView(label("状态", 13, 0xFF8E8E93, true));
        status = label("等待选择文件…", 15, 0xFF1C1C1E, false);
        status.setPadding(0, dp(8), 0, 0);
        card2.addView(status);
        root.addView(card2, new LinearLayout.LayoutParams(-1, 0, 1f));

        setContentView(root);
    }

    private void openPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(intent, "选择压缩包"), REQ_PICK);
        } catch (Exception e) {
            toast("打不开文件选择器: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            handleUri(data.getData());
        }
    }

    /** 读取外部 Uri 到应用缓存；保留原扩展名以便 doExtract 判断格式。 */
    private void handleUri(Uri uri) {
        String display = queryName(uri);
        final String baseName = normalizeBase(display);
        try {
            String ext = "";
            int dot = display.lastIndexOf('.');
            if (dot > 0) ext = display.substring(dot).toLowerCase(Locale.US);
            File cache = new File(getCacheDir(), "incoming_" + System.currentTimeMillis() + ext);
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("读不到文件内容");
            copy(in, new FileOutputStream(cache));
            in.close();
            log("已读取: " + display + "\n开始解压…");
            startExtract(cache, baseName);
        } catch (Throwable e) {
            crashLog("handleUri", e);
            log("读取失败: " + e);
        }
    }

    private String queryName(Uri uri) {
        String name = null;
        try {
            Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx);
                c.close();
            }
        } catch (Exception e) {}
        if (name == null) name = "archive";
        return name;
    }

    private String normalizeBase(String display) {
        String n = display;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("[^\\w\\u4e00-\\u9fa5-]", "_");
        return n.isEmpty() ? "archive" : n;
    }

    /** 在后台线程启动解压，避免阻塞 UI 线程。 */
    private void startExtract(final File file, final String baseName) {
        new Thread(new Runnable() {
            public void run() { doExtract(file, baseName); }
        }).start();
    }

    /** 解压主流程：按扩展名分派到 zip / rar / 7z 引擎，最后对视频发媒体扫描广播。 */
    private void doExtract(File file, String baseName) {
        String path = file.getAbsolutePath().toLowerCase(Locale.US);
        List<String> videos = new ArrayList<String>();
        int count = 0;
        int skipped = 0;
        try {
            // ZIP：Android 运行时自带 java.util.zip 相关类，用 Commons Compress 统一读取
            if (path.endsWith(".zip")) {
                ZipArchiveInputStream zis = new ZipArchiveInputStream(new FileInputStream(file));
                ArchiveEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    if (writeOne(zis, e.getName(), baseName, videos)) count++; else skipped++;
                }
                zis.close();
            // RAR：junrar 纯 Java 实现（RAR4/partial RAR5）
            } else if (path.endsWith(".rar")) {
                Archive rar = new Archive(file);
                java.util.List<FileHeader> headers = rar.getFileHeaders();
                for (FileHeader fh : headers) {
                    if (fh.isDirectory()) continue;
                    String nm = fh.getFileNameString();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    rar.extractFile(fh, bos);
                    ByteArrayInputStream bis = new ByteArrayInputStream(bos.toByteArray());
                    if (writeOne(bis, nm, baseName, videos)) count++; else skipped++;
                    bis.close();
                    bos.close();
                }
                rar.close();
            // 7Z：SevenZFile 支持随机访问，依赖 xz 库
            } else if (path.endsWith(".7z")) {
                SevenZFile szf = new SevenZFile(file);
                SevenZArchiveEntry e;
                while ((e = szf.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    if (writeOne(new SevenZStream(szf), e.getName(), baseName, videos)) count++; else skipped++;
                }
                szf.close();
            } else {
                log("不支持的格式，只认 .zip / .rar / .7z");
                return;
            }
            final int c = count, s = skipped;
            if (videoToAlbum.isChecked() && videos.size() > 0) {
                final String[] arr = videos.toArray(new String[0]);
                MediaScannerConnection.scanFile(this, arr, null, null);
            }
            log("解压完成：成功 " + c + " 个文件" + (s > 0 ? ("，跳过 " + s + " 个") : "") +
                    (videos.size() > 0 ? ("\n其中 " + videos.size() + " 个视频已放入相册") : ""));
        } catch (Throwable e) {
            crashLog("doExtract", e);
            log("解压失败: " + e);
        }
    }

    private static class SevenZStream extends InputStream {
        private final SevenZFile f;
        SevenZStream(SevenZFile f) { this.f = f; }
        public int read() { try { return f.read(); } catch (Exception e) { return -1; } }
        public int read(byte[] b) { try { return f.read(b); } catch (Exception e) { return -1; } }
        public int read(byte[] b, int o, int l) { try { return f.read(b, o, l); } catch (Exception e) { return -1; } }
    }

    /** 处理单个压缩包条目：视频进相册目录，其他进下载目录；做路径穿越防护与重名处理。 */
    private boolean writeOne(InputStream in, String entryPath, String baseName, List<String> videos) {
        String name = entryPath.replace('\\', '/');
        if (name.contains("..")) name = name.replace("..", "_");
        while (name.startsWith("/")) name = name.substring(1);
        int slash = name.lastIndexOf('/');
        String fileName = slash >= 0 ? name.substring(slash + 1) : name;
        String subDir = slash > 0 ? name.substring(0, slash) : "";
        if (fileName.isEmpty()) return false;

        File dir;
        if (videoToAlbum.isChecked() && isVideo(fileName)) {
            dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera");
        } else {
            File dl = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "DSH-Go/解压输出/" + baseName + (subDir.isEmpty() ? "" : "/" + subDir));
            dir = dl;
        }
        if (!dir.exists()) dir.mkdirs();
        File out = uniqueFile(dir, fileName);
        try {
            OutputStream os = new FileOutputStream(out);
            copy(in, os);
            os.close();
            if (videoToAlbum.isChecked() && isVideo(fileName)) videos.add(out.getAbsolutePath());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 同名文件自动追加 (1)(2)… 序号，避免覆盖已有文件。 */
    private File uniqueFile(File dir, String fileName) {
        File f = new File(dir, fileName);
        if (!f.exists()) return f;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int i = 1;
        while (f.exists()) {
            f = new File(dir, stem + "(" + i + ")" + ext);
            i++;
        }
        return f;
    }

    /** 按扩展名判断是否为视频文件。 */
    private boolean isVideo(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.US);
        for (String v : VIDEO_EXT) if (v.equals(ext)) return true;
        return false;
    }

    /** 64KB 缓冲区流式拷贝。 */
    private void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }

    private void log(final String msg) {
        handler.post(new Runnable() {
            public void run() { status.setText(msg); }
        });
    }

    private void toast(final String msg) {
        handler.post(new Runnable() {
            public void run() { Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show(); }
        });
    }
}
