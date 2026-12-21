package vn.edu.course.helloworld;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

/** UI-only state: never retain an Activity, View, token or password. */
public class HomeUiViewModel extends ViewModel {
    ZoloApi.UserDto editingFriend;
    String friendAlias;
    int friendLabel;
    boolean friendFavorite;
    private final SavedStateHandle state;
    public HomeUiViewModel(SavedStateHandle state) { this.state = state; }
    int section() { Integer value = state.get("section"); return value == null ? R.id.nav_contacts : value; }
    void section(int value) { state.set("section", value); }
    String query() { String value = state.get("query"); return value == null ? "" : value; }
    void query(String value) { state.set("query", value); }
    int filter() { Integer value = state.get("filter"); return value == null ? R.id.filterAll : value; }
    void filter(int value) { state.set("filter", value); }
}
