package vn.edu.course.helloworld;

import android.webkit.WebView;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Android-only presentation after CallActivity has validated its trusted TV5 page. */
final class AdaptiveCallStyle {
    private AdaptiveCallStyle() { }
    static void apply(WebView webView) {
        try (InputStream input=webView.getContext().getAssets().open("adaptive_call.css")) {
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            byte[] bytes=new byte[4096]; int count;
            while((count=input.read(bytes))!=-1) output.write(bytes,0,count);
            String css=new String(output.toByteArray(),StandardCharsets.UTF_8);
            webView.evaluateJavascript("(()=>{let s=document.getElementById('zolo-adaptive');"
                    +"if(!s){s=document.createElement('style');s.id='zolo-adaptive';document.head.appendChild(s)}"
                    +"s.textContent="+JSONObject.quote(css)+"})()",null);
            webView.getSettings().setTextZoom(Math.round(100*webView.getResources().getConfiguration().fontScale));
            String language=webView.getResources().getConfiguration().getLocales().get(0).getLanguage();
            if ("en".equals(language)) {
                try(InputStream script=webView.getContext().getAssets().open("adaptive_call_labels.js")) {
                    output.reset();
                    while((count=script.read(bytes))!=-1) output.write(bytes,0,count);
                    webView.evaluateJavascript("var zoloAdaptiveSource="+new JSONArray(java.util.Arrays.asList(
                            webView.getResources().getStringArray(R.array.adaptive_call_sources)))+";"
                            +"var zoloAdaptiveText="+new JSONArray(java.util.Arrays.asList(
                            webView.getResources().getStringArray(R.array.adaptive_call_labels)))+";"
                            +"var zoloAdaptiveParticipants="+JSONObject.quote(webView.getContext().getString(R.string.adaptive_call_participants))+";"
                            +"var zoloAdaptiveLanguage="+JSONObject.quote(language)+";"
                            +new String(output.toByteArray(),StandardCharsets.UTF_8),null);
                }
            }
        } catch(IOException error) {
            android.util.Log.e("AdaptiveCallStyle","Missing adaptive call stylesheet",error);
        }
    }
}
