package com.example.waclient;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

public class QRActivity extends Activity {
    private ImageView imgQR;
    private TextView txtStatus;
    private EditText editBaseUrl;
    private LinearLayout layoutServerConfig;
    private Handler handler = new Handler();
    private boolean stopped = false;
    private Exception lastError;

    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_qr);

        NetworkHelper.init(this);

        imgQR = (ImageView) findViewById(R.id.imgQR);
        txtStatus = (TextView) findViewById(R.id.txtStatus);
        editBaseUrl = (EditText) findViewById(R.id.editBaseUrl);
        layoutServerConfig = (LinearLayout) findViewById(R.id.layoutServerConfig);
        Button btnSaveServer = (Button) findViewById(R.id.btnSaveServer);
        Button btnRefresh = (Button) findViewById(R.id.btnRefreshQr);

        editBaseUrl.setText(NetworkHelper.getBaseUrl());
        updateServerConfigVisibility();

        btnSaveServer.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                NetworkHelper.setBaseUrl(QRActivity.this, editBaseUrl.getText().toString());
                txtStatus.setText("Server salvato");
                updateServerConfigVisibility();
                refreshQR();
            }
        });

        btnRefresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                refreshQR();
            }
        });

        refreshQR();
    }

    protected void onDestroy() {
        stopped = true;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void updateServerConfigVisibility() {
        String url = NetworkHelper.getBaseUrl();
        boolean configured = url != null && url.length() > 0;
        layoutServerConfig.setVisibility(configured ? View.GONE : View.VISIBLE);
    }

    private void showServerConfigOnError() {
        layoutServerConfig.setVisibility(View.VISIBLE);
    }

    private void refreshQR() {
        txtStatus.setText("Connessione al server...");
        new AsyncTask<Void, Void, String>() {
            protected String doInBackground(Void... values) {
                try {
                    lastError = null;
                    return NetworkHelper.get("/qr");
                } catch (Exception e) {
                    lastError = e;
                    return null;
                }
            }

            protected void onPostExecute(String result) {
                if (stopped) return;
                if (result == null) {
                    txtStatus.setText(NetworkHelper.describe(lastError));
                    showServerConfigOnError();
                    checkLogin();
                    return;
                }

                try {
                    JSONObject obj = new JSONObject(result);
                    String b64 = obj.getString("qr");
                    if (b64.indexOf(',') >= 0) b64 = b64.substring(b64.indexOf(',') + 1);

                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    imgQR.setImageBitmap(bmp);
                    txtStatus.setText("Scansiona il QR con WhatsApp");
                    scheduleLoginCheck();
                } catch (Exception e) {
                    txtStatus.setText("QR non leggibile");
                    scheduleQrRefresh();
                }
            }
        }.execute();
    }

    private void checkLogin() {
        new AsyncTask<Void, Void, Boolean>() {
            protected Boolean doInBackground(Void... values) {
                try {
                    lastError = null;
                    String response = NetworkHelper.get("/status");
                    JSONObject obj = new JSONObject(response);
                    return Boolean.valueOf(obj.optBoolean("ready", false));
                } catch (Exception e) {
                    lastError = e;
                    return Boolean.FALSE;
                }
            }

            protected void onPostExecute(Boolean ok) {
                if (stopped) return;
                if (ok.booleanValue()) {
                    startActivity(new Intent(QRActivity.this, MainActivity.class));
                    finish();
                } else {
                    txtStatus.setText(NetworkHelper.describe(lastError));
                    showServerConfigOnError();
                    scheduleQrRefresh();
                }
            }
        }.execute();
    }

    private void scheduleQrRefresh() {
        handler.postDelayed(new Runnable() {
            public void run() {
                refreshQR();
            }
        }, 3000);
    }

    private void scheduleLoginCheck() {
        handler.postDelayed(new Runnable() {
            public void run() {
                checkLogin();
            }
        }, 5000);
    }
}
