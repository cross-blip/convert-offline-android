package test.picker;
import android.app.*;
import android.os.*;
import android.view.accessibility.*;
public final class Save extends Instrumentation {
  public void onCreate(Bundle args) { super.onCreate(args); start(); }
  private boolean press(AccessibilityNodeInfo n) {
    if(n == null) return false;
    String pkg=String.valueOf(n.getPackageName());
    if(pkg.contains("documentsui") && "Save".equalsIgnoreCase(String.valueOf(n.getText()))) {
      android.util.Log.i("PickerTest","Save control "+n);
      for(AccessibilityNodeInfo button=n; button!=null; button=button.getParent()) {
        if(button.isClickable() && button.isEnabled())
          return button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
      }
    }
    for(int i=0;i<n.getChildCount();i++) if(press(n.getChild(i))) return true;
    return false;
  }
  public void onStart() {
    Bundle result=new Bundle();
    boolean pressed=false;
    for(int i=0;i<12&&!pressed;i++){pressed=press(getUiAutomation().getRootInActiveWindow());if(!pressed) SystemClock.sleep(350);}
    result.putString("system_save", String.valueOf(pressed));
    finish(pressed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
  }
}
