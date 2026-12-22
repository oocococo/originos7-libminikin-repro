package com.repro.boringlayout;

import android.app.Activity;
import android.os.Bundle;
import android.text.BoringLayout;
import android.text.TextPaint;
import android.widget.TextView;
import java.util.concurrent.CountDownLatch;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final TextView tv = new TextView(this);
        tv.setText("Running pure public API BoringLayout.isBoring() repro...");
        tv.setTextSize(18f);
        tv.setPadding(48, 120, 48, 48);
        setContentView(tv);

        // Pre-create fresh TextViews on the main thread so each round starts with
        // a fresh underlying MeasuredData (vector capacity = 0).
        final int rounds = 50;
        final TextPaint[] basePaints = new TextPaint[rounds];
        for (int r = 0; r < rounds; r++) {
            TextView tmp = new TextView(this);
            tmp.setText("中文，测试！");
            tmp.setTextSize(18f);
            tmp.measure(0, 0);
            basePaints[r] = tmp.getPaint();
        }

        new Thread(() -> {
            final String[] texts = new String[8];
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < texts.length; i++) {
                while (sb.length() < (16 << i)) {
                    sb.append("中文，测试！「引号」a1");
                }
                texts[i] = sb.toString();
            }

            final int threads = 6;
            for (int round = 0; round < rounds; round++) {
                final TextPaint basePaint = basePaints[round];
                for (int k = 0; k < texts.length; k++) {
                    final String s = texts[k];
                    final CountDownLatch start = new CountDownLatch(1);
                    final CountDownLatch done = new CountDownLatch(threads);
                    for (int t = 0; t < threads; t++) {
                        // Standard public copy constructor: each thread owns its own TextPaint
                        // instance, but OriginOS Paint.setClassVariablesFrom() shallow-copies
                        // mCurrentMeasuredData across all copies.
                        final TextPaint threadLocalPaint = new TextPaint(basePaint);
                        new Thread(() -> {
                            try {
                                start.await();
                                for (int i = 0; i < 40; i++) {
                                    BoringLayout.isBoring(s, threadLocalPaint);
                                }
                            } catch (InterruptedException ignored) {
                            } finally {
                                done.countDown();
                            }
                        }, "boring-pub-" + t).start();
                    }
                    start.countDown();
                    try {
                        done.await();
                    } catch (InterruptedException ignored) {}
                }
            }
            runOnUiThread(() -> tv.setText("Completed 50 rounds without crash"));
        }, "runner").start();
    }
}
