package vn.edu.course.helloworld;

import android.os.Bundle;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

public class StatusDraftViewModel extends ViewModel {
    private final SavedStateHandle state;
    public StatusDraftViewModel(SavedStateHandle state) { this.state = state; }
    Bundle draft() { return state.get("draft"); }
    void draft(Bundle value) { state.set("draft", value); }
}
