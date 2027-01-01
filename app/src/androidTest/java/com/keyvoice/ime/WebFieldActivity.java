package com.keyvoice.ime;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.WebView;

/**
 * ブラウザと同じ仕組みの入力欄。実際の利用と同じく、キーボードとは別のプロセスで動かす。
 * 試験用 APK 単体には Kotlin の標準ライブラリが入らないため Java で書く。
 */
public class WebFieldActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        WebView web = new WebView(this);
        web.loadData("<textarea style='width:95%;height:200px;font-size:20px'></textarea>", "text/html", "utf-8");
        setContentView(web);
    }
}
