package vn.edu.course.helloworld;

import androidx.lifecycle.ViewModel;

public class FriendSearchViewModel extends ViewModel {
    ZoloApi.UserDto user;
    String source = "PHONE";
    int tab;
}
