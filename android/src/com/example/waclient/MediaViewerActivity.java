package com.example.waclient;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.AsyncTask;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

public class MediaViewerActivity extends Activity {
    private ImageView image;
    private TextView status;
    private String url;

    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_media_viewer);

        image = (ImageView) findViewById(R.id.imgMediaFull);
        status = (TextView) findViewById(R.id.txtMediaStatus);
        ImageButton close = (ImageButton) findViewById(R.id.btnCloseViewer);

        url = getIntent().getStringExtra("url");
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                finish();
            }
        });

        loadImage();
    }

    private void loadImage() {
        if (url == null || url.length() == 0) {
            status.setText("Immagine non disponibile");
            return;
        }
        Bitmap cached = ImageCache.get("viewer:" + url);
        if (cached != null) {
            status.setVisibility(View.GONE);
            image.setImageBitmap(cached);
            return;
        }
        if (!ImageCache.beginLoad("viewer:" + url)) {
            status.setText("Immagine in caricamento...");
            return;
        }

        new AsyncTask<Void, Void, Bitmap>() {
            protected Bitmap doInBackground(Void... values) {
                try {
                    return MediaHelper.loadViewerBitmap(url);
                } catch (Exception e) {
                    return null;
                }
            }

            protected void onPostExecute(Bitmap bitmap) {
                ImageCache.endLoad("viewer:" + url);
                if (bitmap == null) {
                    status.setText("Immagine non apribile");
                    return;
                }
                status.setVisibility(View.GONE);
                image.setImageBitmap(bitmap);
            }

            protected void onCancelled() {
                ImageCache.endLoad("viewer:" + url);
            }
        }.execute();
    }
}
