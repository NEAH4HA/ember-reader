package io.github.neah4ha.ember;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebView;

/**
 * WebView whose text-selection menu offers exactly three actions:
 * Copy, Dictionary and Translate.
 */
public class ReaderWebView extends WebView {

    public interface SelectionActions {
        /** @param action one of R.id.menu_copy, R.id.menu_define, R.id.menu_translate */
        void onSelectionAction(int action, ActionMode mode);
    }

    private SelectionActions actions;

    public ReaderWebView(Context c, AttributeSet a) {
        super(c, a);
    }

    public void setSelectionActions(SelectionActions a) {
        actions = a;
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback cb, int type) {
        return super.startActionMode(new Wrap(cb), type);
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback cb) {
        return super.startActionMode(new Wrap(cb));
    }

    private void customize(Menu m) {
        m.clear();
        m.add(Menu.NONE, R.id.menu_copy, 0, "Copy");
        m.add(Menu.NONE, R.id.menu_define, 1, "Dictionary");
        m.add(Menu.NONE, R.id.menu_translate, 2, "Translate");
        for (int i = 0; i < m.size(); i++) m.getItem(i).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
    }

    private final class Wrap extends ActionMode.Callback2 {
        private final ActionMode.Callback inner;

        Wrap(ActionMode.Callback inner) {
            this.inner = inner;
        }

        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            boolean ok = inner.onCreateActionMode(mode, menu);
            customize(menu);
            return ok;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            inner.onPrepareActionMode(mode, menu);
            customize(menu);
            return true;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            int id = item.getItemId();
            if (actions != null && (id == R.id.menu_copy || id == R.id.menu_define || id == R.id.menu_translate)) {
                actions.onSelectionAction(id, mode);
                return true;
            }
            return inner.onActionItemClicked(mode, item);
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            inner.onDestroyActionMode(mode);
        }

        @Override
        public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
            if (inner instanceof ActionMode.Callback2) ((ActionMode.Callback2) inner).onGetContentRect(mode, view, outRect);
            else super.onGetContentRect(mode, view, outRect);
        }
    }
}
