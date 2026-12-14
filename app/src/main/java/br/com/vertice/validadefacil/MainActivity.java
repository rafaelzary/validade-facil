package br.com.vertice.validadefacil;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.webkit.WebSettings;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.BufferedReader;
import java.io.OutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView webView;
    private static final int REQ_NOTIFICATIONS = 501;
    private static final int REQ_SAVE_BACKUP = 502;
    private static final int REQ_OPEN_BACKUP = 503;
    private ValueCallback<Uri[]> backupFileCallback;
    private String pendingBackupJson;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(android.graphics.Color.rgb(16,21,28));
        getWindow().setNavigationBarColor(android.graphics.Color.rgb(16,21,28));
        webView = new WebView(this);
        webView.setBackgroundColor(android.graphics.Color.rgb(16,21,28));
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        webView.addJavascriptInterface(new AndroidBridge(this), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback,
                    FileChooserParams fileChooserParams) {
                if (backupFileCallback != null) backupFileCallback.onReceiveValue(null);
                backupFileCallback = filePathCallback;
                try {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/json");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/json", "application/octet-stream"});
                    startActivityForResult(intent, REQ_OPEN_BACKUP);
                    return true;
                } catch (Exception e) {
                    backupFileCallback = null;
                    filePathCallback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, "Não foi possível abrir os arquivos para restaurar o backup.", Toast.LENGTH_LONG).show();
                    return false;
                }
            }
        });
        webView.setWebViewClient(new WebViewClient());
        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
        NotificationScheduler.createChannel(this);
    }

    @Override protected void onResume() {
        super.onResume();
        NotificationScheduler.rescheduleSaved(this);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_BACKUP) {
            if (backupFileCallback != null) {
                Uri[] results = resultCode == RESULT_OK && data != null && data.getData() != null
                    ? new Uri[]{data.getData()} : null;
                backupFileCallback.onReceiveValue(results);
                backupFileCallback = null;
            }
            return;
        }
        if (requestCode == REQ_SAVE_BACKUP) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && pendingBackupJson != null) {
                Uri uri = data.getData();
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new IOException("Não foi possível abrir o destino.");
                    out.write(pendingBackupJson.getBytes(StandardCharsets.UTF_8));
                    Toast.makeText(this, "Backup salvo com sucesso!", Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Não foi possível salvar o backup. Tente outro local.", Toast.LENGTH_LONG).show();
                }
            } else {
                Toast.makeText(this, "Exportação cancelada.", Toast.LENGTH_SHORT).show();
            }
            pendingBackupJson = null;
        }
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed();
    }

    public class AndroidBridge {
        private final Context context;
        AndroidBridge(Context c) { context = c.getApplicationContext(); }

        @JavascriptInterface public void exportBackup(String json) {
            runOnUiThread(() -> {
                try {
                    pendingBackupJson = json == null ? "" : json;
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/json");
                    intent.putExtra(Intent.EXTRA_TITLE, "validade-facil-backup-" +
                        new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date()) + ".json");
                    startActivityForResult(intent, REQ_SAVE_BACKUP);
                } catch (Exception e) {
                    pendingBackupJson = null;
                    Toast.makeText(MainActivity.this, "Não foi possível abrir a tela para salvar o backup.", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface public void scheduleAlerts(String json) {
            getSharedPreferences(NotificationScheduler.PREFS, MODE_PRIVATE).edit().putString(NotificationScheduler.DATA_KEY, json).apply();
            NotificationScheduler.schedule(context, json);
        }

        @JavascriptInterface public void requestPermissions() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    MainActivity.this.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
                } else {
                    Toast.makeText(MainActivity.this, "Permissão de notificações verificada.", Toast.LENGTH_SHORT).show();
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
                    if (!am.canScheduleExactAlarms()) {
                        try {
                            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception ignored) { }
                    }
                }
                NotificationScheduler.rescheduleSaved(MainActivity.this);
            });
        }

        @JavascriptInterface public void scanBarcode() {
            runOnUiThread(() -> {
                try {
                    GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8,
                            Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_CODE_128)
                        .enableAutoZoom()
                        .build();
                    GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(MainActivity.this, options);
                    scanner.startScan()
                        .addOnSuccessListener(barcode -> {
                            String value = barcode.getRawValue();
                            if (value != null) webView.evaluateJavascript(
                                "window.onBarcodeScanned(" + JSONObject.quote(value) + ")", null);
                        })
                        .addOnCanceledListener(() -> webView.evaluateJavascript("window.onBarcodeScanCanceled()", null))
                        .addOnFailureListener(error -> webView.evaluateJavascript(
                            "window.onBarcodeScanError(" + JSONObject.quote("Não foi possível abrir o leitor. Verifique o Google Play Services e tente novamente.") + ")", null));
                } catch (Exception e) {
                    webView.evaluateJavascript("window.onBarcodeScanError(" +
                        JSONObject.quote("Leitor indisponível neste aparelho. Verifique o Google Play Services.") + ")", null);
                }
            });
        }

        @JavascriptInterface public void lookupProduct(String barcode) {
            new Thread(() -> {
                JSONObject result = new JSONObject();
                HttpURLConnection connection = null;
                try {
                    String safeCode = barcode == null ? "" : barcode.replaceAll("[^0-9]", "");
                    if (safeCode.isEmpty() || safeCode.length() > 20) throw new Exception("Código inválido");
                    URL url = new URL("https://world.openfoodfacts.org/api/v2/product/" + safeCode + ".json");
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setRequestMethod("GET");
                    connection.setConnectTimeout(10000);
                    connection.setReadTimeout(10000);
                    connection.setRequestProperty("User-Agent", "ValidadeFacil/2.2 (Android)");
                    int status = connection.getResponseCode();
                    if (status != 200) throw new Exception("Produto não encontrado");
                    BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder body = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                    reader.close();
                    JSONObject response = new JSONObject(body.toString());
                    JSONObject product = response.optJSONObject("product");
                    if (response.optInt("status") != 1 || product == null) throw new Exception("Produto não encontrado na base");
                    result.put("found", true);
                    result.put("barcode", safeCode);
                    result.put("name", product.optString("product_name", ""));
                    result.put("brand", product.optString("brands", ""));
                    result.put("quantity", product.optString("quantity", ""));
                    result.put("categories", product.optString("categories", ""));
                    String image = product.optString("image_front_small_url", "");
                    if (image.isEmpty()) image = product.optString("image_front_url", "");
                    if (image.isEmpty()) image = product.optString("image_url", "");
                    if (image.startsWith("https://")) result.put("imageUrl", image);
                } catch (Exception e) {
                    try { result.put("found", false); result.put("barcode", barcode == null ? "" : barcode); result.put("message", "Código lido, mas o produto não foi localizado na base online."); }
                    catch (Exception ignored) { }
                } finally {
                    if (connection != null) connection.disconnect();
                }
                runOnUiThread(() -> webView.evaluateJavascript("window.onProductLookup(" + result.toString() + ")", null));
            }).start();
        }
    }
}
