package om.buddy.chat;

import android.app.Application;

public class App extends Application {
  @Override public void onCreate() {
    super.onCreate();
    Notifier.channels(this);
  }
}
