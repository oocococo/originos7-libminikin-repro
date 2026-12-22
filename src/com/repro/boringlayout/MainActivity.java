package com.repro.boringlayout;

import android.app.Activity;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.TextPaint;
import android.widget.TextView;
import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;

public class MainActivity extends Activity {
    private void log(String msg) {
        try (FileWriter fw = new FileWriter(new File(getFilesDir(), "out.txt"), true)) {
            fw.write(msg + "\n");
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new File(getFilesDir(), "out.txt").delete();
        final TextView tv = new TextView(this);
        tv.setText("Running MeasuredData.boringLayoutUseMeasuredDataDoFLayout race...");
        tv.setTextSize(18f);
        tv.setPadding(48, 120, 48, 48);
        setContentView(tv);

        try {
            Class<?> mdClass = Class.forName("android.graphics.text.MeasuredData");
            Constructor<?> ctor = mdClass.getDeclaredConstructor();
            ctor.setAccessible(true);

            final Method setMd = Paint.class.getMethod("setMeasuredData", mdClass);
            final Method saveMd = Paint.class.getMethod(
                "getRunAdvanceSaveMeasuredData",
                CharSequence.class, int.class, int.class, int.class, int.class, boolean.class, int.class
            );
            final Method doFLayout = Paint.class.getMethod(
                "boringLayoutUseMeasuredDataDoFLayout",
                CharSequence.class, float.class,
                boolean.class, boolean.class, boolean.class, boolean.class, boolean.class, boolean.class,
                int.class, int.class
            );
            final Method setLen = Paint.class.getMethod("setCurrentMeasuredDataTextLength", int.class);

            final String[] steps = new String[8];
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < steps.length; i++) {
                while (sb.length() < (16 << i)) {
                    sb.append("中文，测试！「引号」a1");
                }
                steps[i] = sb.toString();
            }

            final int threads = 6;
            for (int round = 0; round < 50; round++) {
                final TextPaint p = new TextPaint();
                p.setTextSize(42f);
                final Object freshMd = ctor.newInstance();
                setMd.invoke(p, freshMd);

                for (int k = 0; k < steps.length; k++) {
                    final String s = steps[k];
                    final int len = s.length();
                    setLen.invoke(p, len);
                    saveMd.invoke(p, s, 0, len, 0, len, false, len);

                    final CountDownLatch start = new CountDownLatch(1);
                    final CountDownLatch done = new CountDownLatch(threads);
                    for (int t = 0; t < threads; t++) {
                        new Thread(() -> {
                            try {
                                start.await();
                                for (int i = 0; i < 200; i++) {
                                    doFLayout.invoke(p, s, 42f, true, true, true, true, true, true, 0, len);
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                done.countDown();
                            }
                        }, "fl-race-" + t).start();
                    }
                    start.countDown();
                    done.await();
                }
                if ((round & 7) == 7) {
                    log("round " + round + " survived");
                }
            }
            log("ALL 50 ROUNDS SURVIVED");
            tv.setText("Completed 50 rounds without crash");
        } catch (Throwable e) {
            log("Setup failed (expected on standard AOSP): " + e);
            tv.setText("Not affected / vivo MeasuredData unavailable:\n" + e);
        }
    }
}
