package club.practicaintegral.pasos;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.content.pm.PackageInfo;
import android.net.http.SslError;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceResponse;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;

import android.content.ActivityNotFoundException;
import android.speech.RecognizerIntent;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Pantalla de la app: muestra la misma web de siempre (diseño, música, avisos, pantalla del ordenador)
 * y le da los pasos del podómetro del teléfono a través de "AndroidPasos".
 */
public class MainActivity extends Activity {
    private static final String WEB = "https://gcalabro12.github.io/Amable-PC/";
    private static final String HOST = "gcalabro12.github.io";
    private WebView web;
    private LinearLayout overlay;
    private TextView overlayText;
    private LinearLayout sellos;
    private TextView verText;
    private Button retryBtn, webViewBtn; // solo se ven si algo falla
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable quitarPantallaEncendida = () -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    private final List<String> jsErrors = new ArrayList<>();
    private boolean loaded, problem;
    private static final int REQ_DICTAR = 42;
    private static final int REQ_SALUD = 43;
    // Con la app delante, cada 30 s se vuelve a mirar lo que dice Samsung Health
    private final Runnable leerSalud = new Runnable() {
        @Override public void run() {
            HealthSteps.refresh(MainActivity.this);
            handler.postDelayed(this, 30_000);
        }
    };

    // ¿La app se está viendo? La web lo pregunta para no avisar de la vista con la app cerrada o la pantalla bloqueada
    private volatile boolean enPantalla;

    @Override
    protected void onStart() {
        super.onStart();
        enPantalla = true;
    }

    @Override
    protected void onStop() {
        enPantalla = false;
        super.onStop();
    }

    // Al cerrar la app del todo se apaga también el visor web: si no, seguía vivo (y hablando) junto al contador
    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (web != null) { root.removeView(web); web.destroy(); web = null; }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(leerSalud);
        handler.post(leerSalud);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(leerSalud);
        super.onPause();
    }
    private FrameLayout root;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        CrashLog.install(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0F172A);
        root.addView(buildOverlay(), new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // Si la última vez algo falló, se enseña aquí para poder arreglarlo
        String crash = CrashLog.takeLast(this);
        if (crash != null) showProblem("La última vez la app falló:\n" + crash);

        handler.post(liveSteps);
        askPermissions();
        // El visor web se crea después de dibujar la pantalla: si falla, al menos se ve el contador
        root.post(() -> handler.postDelayed(this::initWeb, 300));
    }

    // Pasos en grande en la capa nativa mientras carga (o si la web no se puede mostrar)
    private final Runnable liveSteps = new Runnable() {
        @Override public void run() {
            if (!problem && overlay.getVisibility() == View.VISIBLE) {
                overlayText.setText("Cargando…"); // ya no se enseñan los pasos aquí
            }
            handler.postDelayed(this, 2000);
        }
    };

    private void initWeb() {
        try {
            web = new WebView(this);
        } catch (Throwable t) {
            showProblem("No se pudo abrir el visor web del teléfono:\n" + t);
            return;
        }
        web.setBackgroundColor(0xFF0F172A);
        root.addView(web, 0, new FrameLayout.LayoutParams(-1, -1));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.addJavascriptInterface(new Bridge(), "AndroidPasos");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && jsErrors.size() < 6)
                    jsErrors.add(m.message() + " (línea " + m.lineNumber() + ")");
                return false;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                // Otros enlaces (GitHub, ajustes…) se abren fuera
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (RuntimeException ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url.startsWith("file:")) { loaded = true; overlay.setVisibility(View.GONE); return; }
                // ¿Se ve algo? Si la página quedó vacía, se explica en pantalla
                view.evaluateJavascript("(function(){try{return document.body.innerText.length}catch(e){return -1}})()", v -> {
                    int len;
                    try { len = Integer.parseInt(v.replace("\"", "")); } catch (RuntimeException e) { len = -1; }
                    if (len > 30) { loaded = true; overlay.setVisibility(View.GONE); }
                    else showProblem("La página se ha cargado vacía (" + len + ").");
                });
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (!req.isForMainFrame()) return;
                int code = err.getErrorCode();
                if (code == ERROR_HOST_LOOKUP || code == ERROR_CONNECT || code == ERROR_TIMEOUT) {
                    // Sin internet: página sencilla con los pasos, que sigue contando igual
                    view.loadUrl("file:///android_asset/sin-conexion.html");
                } else {
                    showProblem("Error al cargar (" + code + "): " + err.getDescription());
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
                if (req.isForMainFrame()) showProblem("El servidor respondió " + res.getStatusCode());
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler h, SslError e) {
                h.cancel();
                showProblem("Error de seguridad (SSL " + e.getPrimaryError() + "). Revisa la fecha y hora del teléfono.");
            }
        });
        web.loadUrl(WEB);
        handler.postDelayed(() -> { if (!loaded) showProblem("La página no termina de cargar."); }, 20000);
    }

    /** Capa nativa encima de la web: «Cargando…» y, si algo falla, qué ha pasado y botones para arreglarlo. */
    private View buildOverlay() {
        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(0xFF0F172A);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        overlay.setPadding(pad, pad, pad, pad);
        // Pantalla de carga: logotipo, nombre y pasos de hoy. Los botones de arreglo solo salen si algo falla.
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        int lg = (int) (88 * getResources().getDisplayMetrics().density);
        overlay.addView(logo, new LinearLayout.LayoutParams(lg, lg));
        TextView title = new TextView(this);
        title.setText("Amable PC");
        title.setTextColor(0xFFFACC15);
        title.setTextSize(28);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, pad / 2, 0, pad / 2);
        overlay.addView(title);
        overlayText = new TextView(this);
        overlayText.setTextColor(0xFFCBD5E1);
        overlayText.setTextSize(17);
        overlayText.setGravity(Gravity.CENTER);
        overlayText.setText("Cargando…");
        overlay.addView(overlayText);
        // Sellos y versiones (la de la web es la última que se abrió en este móvil)
        float d = getResources().getDisplayMetrics().density;
        sellos = new LinearLayout(this);
        sellos.setOrientation(LinearLayout.HORIZONTAL);
        sellos.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpS = new LinearLayout.LayoutParams(-2, -2);
        lpS.setMargins((int) (4 * d), 0, (int) (4 * d), 0);
        sellos.addView(sello("by Práctica Integral"), lpS);
        sellos.addView(sello("with Grow Panel"), lpS);
        LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(-2, -2);
        lpR.topMargin = pad;
        overlay.addView(sellos, lpR);
        verText = new TextView(this);
        verText.setTextColor(0xFF94A3B8);
        verText.setTextSize(14);
        verText.setGravity(Gravity.CENTER);
        String apk = "?";
        try { apk = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        String webv = getSharedPreferences("amablepc_ui", MODE_PRIVATE).getString("webver", "");
        verText.setText("APK " + apk + (webv.isEmpty() ? "" : " · web " + webv));
        verText.setPadding(0, pad / 2, 0, 0);
        overlay.addView(verText);
        retryBtn = new Button(this);
        retryBtn.setText("↻ Reintentar");
        retryBtn.setVisibility(View.GONE);
        retryBtn.setOnClickListener(v -> {
            loaded = false; problem = false; jsErrors.clear();
            retryBtn.setVisibility(View.GONE); webViewBtn.setVisibility(View.GONE);
            if (sellos != null) sellos.setVisibility(View.VISIBLE);
            if (verText != null) verText.setVisibility(View.VISIBLE);
            overlayText.setTextSize(17);
            overlayText.setText("Cargando…");
            if (web == null) { initWeb(); return; }
            web.loadUrl(WEB);
            handler.postDelayed(() -> { if (!loaded) showProblem("La página no termina de cargar."); }, 20000);
        });
        overlay.addView(retryBtn);
        webViewBtn = new Button(this);
        webViewBtn.setText("Actualizar «Android System WebView»");
        webViewBtn.setVisibility(View.GONE);
        webViewBtn.setOnClickListener(v -> openStore("com.google.android.webview"));
        overlay.addView(webViewBtn);
        return overlay;
    }

    private TextView sello(String t) {
        float d = getResources().getDisplayMetrics().density;
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(0xFF94A3B8);
        v.setTextSize(12);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setPadding((int) (12 * d), (int) (6 * d), (int) (12 * d), (int) (6 * d));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0x00000000);
        g.setStroke((int) d, 0xFF334155);
        g.setCornerRadius(999 * d);
        v.setBackground(g);
        return v;
    }

    private void showProblem(String what) {
        if (loaded && !what.startsWith("La última vez")) return;
        problem = true;
        if (sellos != null) sellos.setVisibility(View.GONE);
        if (verText != null) verText.setVisibility(View.GONE);
        String wv = "?";
        PackageInfo p = WebView.getCurrentWebViewPackage();
        if (p != null) wv = p.packageName + " " + p.versionName;
        StringBuilder sb = new StringBuilder("⚠️ No se puede mostrar la pantalla de Pasos.\n\n")
                .append(what)
                .append("\n\nEl contador de pasos sigue funcionando (mira la notificación).")
                .append("\n\nMándale una captura de esto a Claude.\n\n")
                .append("Android ").append(Build.VERSION.RELEASE).append(" · ").append(Build.MODEL)
                .append("\nWebView: ").append(wv);
        for (String e : jsErrors) sb.append("\n• ").append(e);
        overlayText.setText(sb.toString());
        overlayText.setTextSize(14);
        retryBtn.setVisibility(View.VISIBLE); webViewBtn.setVisibility(View.VISIBLE);
        overlay.setVisibility(View.VISIBLE);
    }

    private void openStore(String pkg) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg)));
        } catch (RuntimeException e) {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)));
        }
    }

    private void askPermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (need.isEmpty()) StepService.start(this);
        else requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_SALUD) { HealthSteps.refresh(this); return; }
        StepService.start(this);
        if (web != null) web.evaluateJavascript("window.nativeRefresh && window.nativeRefresh()", null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SALUD) { HealthSteps.refresh(this); return; }
        if (req != REQ_DICTAR) return;
        String text = null;
        if (res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) text = r.get(0);
        }
        sendDictation(text, text == null ? "No se ha entendido nada. Pulsa 🎤 y vuelve a intentarlo." : null);
    }

    private void sendDictation(String text, String err) {
        if (web == null) return;
        web.evaluateJavascript("window.nativeDictation && window.nativeDictation("
                + (text == null ? "null" : JSONObject.quote(text)) + ","
                + (err == null ? "null" : JSONObject.quote(err)) + ")", null);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true); // no se cierra: el contador y la música siguen
    }

    private boolean activityPermissionOk() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                || checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Funciones que la web puede llamar con window.AndroidPasos.xxx() */
    class Bridge {
        @JavascriptInterface public String getToday() { return StepStore.todayJson(MainActivity.this); }

        /** Pasos de hoy según Samsung Health: {state, steps, at}. */
        @JavascriptInterface public String health() { return HealthSteps.json(); }

        @JavascriptInterface public void healthAsk() { runOnUiThread(() -> HealthSteps.ask(MainActivity.this, REQ_SALUD)); }

        @JavascriptInterface public String getHistory() { return StepStore.historyJson(MainActivity.this); }

        @JavascriptInterface public void setConfig(String json) {
            StepStore.setConfig(MainActivity.this, json);
            sendToService(new Intent(StepService.ACTION_REFRESH));
        }

        @JavascriptInterface public void speak(String text) {
            sendToService(new Intent(StepService.ACTION_SPEAK).putExtra("text", text));
        }

        /** Entrar con Google con el selector de cuentas de Android; el resultado llega a window.googleNativo(token, error). */
        @JavascriptInterface public void entrarGoogle(String clientId) {
            runOnUiThread(() -> Google.entrar(MainActivity.this, clientId, (token, error) ->
                runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.googleNativo && window.googleNativo("
                    + JSONObject.quote(token) + "," + JSONObject.quote(error) + ")", null); })));
        }

        /** La web avisa cada pocos segundos de si el PC está conectado; si deja de avisar, el teléfono vuelve a hablar. */
        @JavascriptInterface public void pcLink(boolean linked) {
            StepService.pcUntil = linked ? System.currentTimeMillis() + 20_000 : 0;
            // Con el PC conectado la pantalla del móvil no se apaga sola (si la web deja de avisar durante 30 s, vuelve a apagarse normal)
            runOnUiThread(() -> {
                handler.removeCallbacks(quitarPantallaEncendida);
                if (linked) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    handler.postDelayed(quitarPantallaEncendida, 30_000);
                } else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        /** Abre el menú de compartir de Android (el navigator.share no funciona en el WebView). */
        @JavascriptInterface public void share(String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, "Recomendar Amable PC"));
            });
        }

        @JavascriptInterface public void addSteps(int n) {
            int[] r = StepStore.addManual(MainActivity.this, n);
            sendToService(new Intent(StepService.ACTION_MANUAL).putExtra("before", r[0]).putExtra("after", r[1]));
        }

        @JavascriptInterface public void resetToday() {
            StepStore.resetToday(MainActivity.this);
            sendToService(new Intent(StepService.ACTION_REFRESH));
        }

        @JavascriptInterface public boolean permissionOk() { return activityPermissionOk(); }

        @JavascriptInterface public boolean visible() { return enPantalla; }
        @JavascriptInterface public boolean hasSensor() { return StepService.hasSensor; }

        @JavascriptInterface public boolean batteryOk() {
            PowerManager pm = getSystemService(PowerManager.class);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        }

        /** Porcentaje de batería del teléfono (0-100), o -1 si no se sabe. */
        @JavascriptInterface public int battery() {
            BatteryManager bm = getSystemService(BatteryManager.class);
            int v = bm != null ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
            if (v <= 0) {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (level >= 0 && scale > 0) v = level * 100 / scale;
                }
            }
            return v;
        }

        @JavascriptInterface public boolean charging() {
            BatteryManager bm = getSystemService(BatteryManager.class);
            return bm != null && bm.isCharging();
        }

        @JavascriptInterface public void openBatterySettings() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (RuntimeException e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            });
        }

        @JavascriptInterface public void openAppSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))));
        }

        @JavascriptInterface public void askPermissions() { runOnUiThread(MainActivity.this::askPermissions); }

        /** Abre el dictado por voz de Google del teléfono; el texto vuelve a la web con nativeDictation(). */
        @JavascriptInterface public void dictate() {
            runOnUiThread(() -> {
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES");
                i.putExtra(RecognizerIntent.EXTRA_PROMPT, "¿A qué vas a dedicar este bloque?");
                try {
                    startActivityForResult(i, REQ_DICTAR);
                } catch (ActivityNotFoundException e) {
                    sendDictation(null, "Este teléfono no tiene el dictado por voz de Google. Usa el micrófono del teclado.");
                }
            });
        }

        @JavascriptInterface public void webVersion(String v) {
            if (v != null && v.matches("^v[0-9.]+$"))
                getSharedPreferences("amablepc_ui", MODE_PRIVATE).edit().putString("webver", v).apply();
        }

        @JavascriptInterface public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (PackageManager.NameNotFoundException e) {
                return "?";
            }
        }

        private void sendToService(Intent i) {
            if (!activityPermissionOk()) return;
            i.setClass(MainActivity.this, StepService.class);
            try { startForegroundService(i); } catch (RuntimeException ignored) {}
        }
    }
}
