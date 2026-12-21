package vn.edu.course.helloworld;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import org.json.JSONObject;

/** PIN authorizes this login session to sync older messages; skipping never deletes server data. */
public class HistoryPinActivity extends AppCompatActivity {
    private ZoloApi api;
    private String token;
    private long generation;
    private LinearLayout content;
    private TextView status;
    private MaterialButton submit;
    private EditText pin, confirm, password, oldPin;
    private String action;
    private HistoryPinViewModel model;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        api = ZoloApi.get(this);
        token = api.getAccessToken();
        generation = api.sessionGeneration();
        if (!api.hasSession()) { finish(); return; }
        model = new androidx.lifecycle.ViewModelProvider(this).get(HistoryPinViewModel.class);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getColor(R.color.zolo_background));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content);
        setContentView(scroll);
        UiUtils.applyEdgeToEdge(this, scroll);
        text(R.string.history_pin_title, 24);
        text(R.string.history_pin_explanation, 16);
        status = text(R.string.history_pin_loading, 16);
        MaterialButton skip = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        skip.setText(R.string.history_pin_later);
        skip.setOnClickListener(v -> finish());
        content.addView(skip);
        model.updates.observe(this, ignored -> renderState());
        model.load(this, api);
    }

    private void renderState() {
        if (!current()) return;
        if (model.success) {
            InAppNotice.makeText(this, R.string.history_pin_success, InAppNotice.LENGTH_LONG).show();
            setResult(RESULT_OK);
            finish();
            return;
        }
        if (model.state != null && pin == null) form(model.state);
        if (submit != null) submit.setEnabled(!model.busy);
        if (model.busy) status.setText(R.string.history_pin_loading);
        else if (model.error != null) showError(model.error);
    }

    private boolean current() {
        return !isFinishing() && !isDestroyed() && api.sessionGeneration() == generation;
    }

    private void form(JSONObject state) {
        boolean configured = state.optBoolean("configured");
        boolean unlocked = state.optBoolean("unlocked");
        action = !configured ? "setup" : unlocked ? "change" : "unlock";
        status.setText(!configured ? R.string.history_pin_setup_description
                : unlocked ? R.string.history_pin_unlocked_description : R.string.history_pin_locked_description);
        if ("setup".equals(action)) password = input(R.string.history_pin_password, false);
        if ("change".equals(action)) oldPin = input(R.string.history_pin_old, true);
        pin = input("unlock".equals(action) ? R.string.history_pin_enter : R.string.history_pin_new, true);
        if (!"unlock".equals(action)) confirm = input(R.string.history_pin_confirm, true);
        submit = new MaterialButton(this);
        submit.setText("setup".equals(action) ? R.string.history_pin_create
                : "change".equals(action) ? R.string.history_pin_change : R.string.history_pin_restore);
        submit.setOnClickListener(v -> submit());
        content.addView(submit);
        text(R.string.history_pin_forgot_hint, 14);
    }

    private EditText input(int hint, boolean numeric) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextColor(getColor(R.color.zolo_text));
        input.setHintTextColor(getColor(R.color.zolo_text_secondary));
        input.setTextSize(18);
        input.setSingleLine(true);
        input.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setTypeface(android.graphics.Typeface.DEFAULT);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(numeric ? 6 : 72)});
        input.setSaveEnabled(false);
        input.setText(model.fields.get(hint));
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                model.fields.put(hint, s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    private TextView text(int resource, int size) {
        TextView text = new TextView(this);
        text.setText(resource);
        text.setTextSize(size);
        text.setTextColor(getColor(R.color.zolo_text));
        text.setPadding(0, 12, 0, 16);
        content.addView(text);
        return text;
    }

    private void submit() {
        String value = pin.getText().toString();
        if (!value.matches("[0-9]{6}")) { pin.setError(getString(R.string.history_pin_six_digits)); return; }
        if (confirm != null && !value.equals(confirm.getText().toString())) {
            confirm.setError(getString(R.string.history_pin_mismatch)); return;
        }
        if (password != null && password.length() == 0) { password.setError(getString(R.string.history_pin_password)); return; }
        if (oldPin != null && oldPin.length() != 6) { oldPin.setError(getString(R.string.history_pin_six_digits)); return; }
        JSONObject body = new JSONObject();
        try {
            body.put("pin", value);
            if (password != null) body.put("currentPassword", password.getText().toString());
            if (oldPin != null) body.put("oldPin", oldPin.getText().toString());
        } catch (Exception ignored) { return; }
        model.submit(this, api, action, body);
    }

    private void showError(Exception error) {
        runOnUiThread(() -> {
            if (!current()) return;
            String code = error instanceof CollaborationApi.ApiException ? ((CollaborationApi.ApiException) error).code : "";
            int message = "HISTORY_PIN_LOCKED".equals(code) ? R.string.history_pin_rate_limit
                    : "HISTORY_PIN_INVALID".equals(code) ? R.string.history_pin_wrong
                    : "INVALID_PASSWORD".equals(code) ? R.string.history_pin_password_wrong
                    : "HISTORY_PIN_EXISTS".equals(code) ? R.string.history_pin_exists : R.string.history_pin_error;
            status.setText(message);
            if (submit != null) submit.setEnabled(true);
        });
    }
}
