package com.example.limbuspatcher;

interface IAutoPatchCallback {
    void onWatchStateChanged(String stateMessage);
    void onAutoPatchSuccess(int copiedCount);
    void onAutoPatchFailed(String errorMessage);
}
