package app.tempo.podcasts;

import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Keeps content anchors and focus stable when local data arrives or a screen is revisited. */
final class UiMemory {
  interface Anchors {
    int anchorPosition(String anchor);
  }

  private final Map<String, JSONObject> screens =
      new LinkedHashMap<String, JSONObject>(32, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> entry) {
          return size() > 96;
        }
      };

  void capture(String key, View root, ListView list) {
    if (key == null || root == null) return;
    try {
      JSONObject s = new JSONObject();
      if (list != null) {
        s.put("position", list.getFirstVisiblePosition());
        View first = list.getChildAt(0);
        s.put("offset", first == null ? 0 : first.getTop());
        if (first != null && first.getTag() instanceof String) s.put("anchor", first.getTag());
      }
      ScrollView scroll = findScroll(root);
      if (scroll != null) s.put("scroll", scroll.getScrollY());
      View focus = root.findFocus();
      if (focus != null) {
        for (View v = focus;
            v != null;
            v = v.getParent() instanceof View ? (View) v.getParent() : null)
          if (v.getTag() instanceof String) {
            s.put("focus", v.getTag());
            break;
          }
        if (focus instanceof EditText) {
          s.put("start", ((EditText) focus).getSelectionStart());
          s.put("end", ((EditText) focus).getSelectionEnd());
        }
      }
      screens.put(key, s);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  void restore(String key, View root, ListView list) {
    JSONObject s = screens.get(key);
    if (s == null) return;
    restoreList(key, list);
    root.getViewTreeObserver()
        .addOnGlobalLayoutListener(
            new ViewTreeObserver.OnGlobalLayoutListener() {
              @Override
              public void onGlobalLayout() {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                ScrollView scroll = findScroll(root);
                if (scroll != null) scroll.scrollTo(0, s.optInt("scroll"));
                String tag = s.optString("focus");
                View focus = tag.isEmpty() ? null : root.findViewWithTag(tag);
                if (focus != null) {
                  focus.requestFocus();
                  if (focus instanceof EditText) {
                    EditText e = (EditText) focus;
                    int start = Math.max(0, Math.min(e.length(), s.optInt("start", e.length()))),
                        end = Math.max(start, Math.min(e.length(), s.optInt("end", start)));
                    e.setSelection(start, end);
                  }
                }
              }
            });
  }

  void restoreList(String key, ListView list) {
    JSONObject s = screens.get(key);
    if (s == null) return;
    if (list != null) {
      int at = s.optInt("position");
      String anchor = s.optString("anchor");
      ListAdapter adapter = list.getAdapter();
      if (!anchor.isEmpty() && adapter != null)
        for (int n = 0; n < adapter.getCount(); n++) {
          Object item = adapter.getItem(n);
          String id =
              item instanceof Models.Episode
                  ? "episode:" + ((Models.Episode) item).id
                  : item instanceof Models.Show ? "show:" + ((Models.Show) item).url : "";
          if (anchor.equals(id)) {
            at = n;
            break;
          }
        }
      ListAdapter inner = adapter;
      int headers = 0;
      if (inner instanceof HeaderViewListAdapter) {
        headers = ((HeaderViewListAdapter) inner).getHeadersCount();
        inner = ((HeaderViewListAdapter) inner).getWrappedAdapter();
      }
      if (inner instanceof Anchors && !anchor.isEmpty()) {
        int found = ((Anchors) inner).anchorPosition(anchor);
        if (found >= 0) at = headers + found;
      }
      list.setSelectionFromTop(Math.max(0, at), s.optInt("offset"));
    }
  }

  String encode() {
    return new JSONObject(screens).toString();
  }

  void decode(String json) {
    if (json == null) return;
    try {
      JSONObject all = new JSONObject(json);
      for (Iterator<String> i = all.keys(); i.hasNext(); ) {
        String key = i.next();
        JSONObject s = all.optJSONObject(key);
        if (s != null) screens.put(key, s);
      }
    } catch (JSONException ignored) {
    }
  }

  void clear() { screens.clear(); }

  private static ScrollView findScroll(View v) {
    if (v instanceof ScrollView) return (ScrollView) v;
    if (v instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
        ScrollView s = findScroll(((ViewGroup) v).getChildAt(i));
        if (s != null) return s;
      }
    return null;
  }
}
