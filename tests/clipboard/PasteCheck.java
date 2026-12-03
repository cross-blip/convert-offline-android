package test.clipboard;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import java.nio.charset.StandardCharsets;

public final class PasteCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Intent intent = new Intent(getTargetContext(), PasteActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PasteActivity app = (PasteActivity) startActivitySync(intent);
        String[] value = {""};
        for (int attempt = 0; attempt < 50 && value[0].isEmpty(); attempt++) {
            runOnMainSync(() -> {
                if (app.hasWindowFocus()) {
                    app.field.onTextContextMenuItem(android.R.id.paste);
                    value[0] = app.field.getText().toString();
                }
            });
            if (value[0].isEmpty()) SystemClock.sleep(100);
        }
        Bundle result = new Bundle();
        result.putString("clipboard_text_b64", Base64.encodeToString(
                value[0].getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        finish(value[0].isEmpty() ? Activity.RESULT_CANCELED : Activity.RESULT_OK, result);
    }
}
