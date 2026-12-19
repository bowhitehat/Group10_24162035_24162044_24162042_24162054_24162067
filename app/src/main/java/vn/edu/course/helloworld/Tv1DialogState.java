package vn.edu.course.helloworld;

import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.text.Editable;
import android.text.TextWatcher;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;

/** In-memory dialog drafts. Password fields are never written to saved state or disk. */
public class Tv1DialogState extends ViewModel {
    String key;
    int generation;
    Object[] payload;
    final ArrayList<String> fields = new ArrayList<>();
    static Tv1DialogState get(AppCompatActivity activity) {
        return new ViewModelProvider(activity).get(Tv1DialogState.class);
    }
    static void show(AppCompatActivity activity, String key, MaterialAlertDialogBuilder builder) {
        Tv1DialogState state = get(activity);
        if (!key.equals(state.key)) state.fields.clear();
        state.key = key;
        int generation = ++state.generation;
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(ignored -> {
            if (!activity.isChangingConfigurations() && generation == state.generation) { state.key = null; state.fields.clear(); state.payload = null; }
        });
        dialog.show();
        ArrayList<EditText> inputs = new ArrayList<>();
        collect(dialog.getWindow().getDecorView(), inputs);
        for (int i = 0; i < inputs.size(); i++) {
            final int index = i;
            EditText input = inputs.get(i);
            if (i < state.fields.size()) input.setText(state.fields.get(i));
            else state.fields.add(input.getText().toString());
            input.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    if (key.equals(state.key) && index < state.fields.size()) state.fields.set(index, s.toString());
                }
                public void afterTextChanged(Editable value) {}
            });
        }
    }
    private static void collect(View view, ArrayList<EditText> result) {
        if (view instanceof EditText) result.add((EditText) view);
        else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), result);
        }
    }
}
