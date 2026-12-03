package test.clipboard;

import android.app.Activity;
import android.os.Bundle;
import android.widget.EditText;

public final class PasteActivity extends Activity {
    EditText field;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        field = new EditText(this);
        setContentView(field);
        field.requestFocus();
    }
}
