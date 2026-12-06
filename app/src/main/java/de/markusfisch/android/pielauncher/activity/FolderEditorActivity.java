package de.markusfisch.android.pielauncher.activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import de.markusfisch.android.pielauncher.R;
import de.markusfisch.android.pielauncher.adapter.FolderAppsAdapter;
import de.markusfisch.android.pielauncher.app.PieLauncherApp;
import de.markusfisch.android.pielauncher.content.Apps;
import de.markusfisch.android.pielauncher.content.Database;
import de.markusfisch.android.pielauncher.content.Folder;
import de.markusfisch.android.pielauncher.content.LauncherItemKey;
import de.markusfisch.android.pielauncher.graphics.BackgroundBlur;
import de.markusfisch.android.pielauncher.graphics.ToolbarBackground;
import de.markusfisch.android.pielauncher.view.SystemBars;
import de.markusfisch.android.pielauncher.widget.Dialog;

public class FolderEditorActivity extends Activity {
	private static final String EXTRA_ID = "folder_id";
	private static final String EXTRA_DISCARD = "discard_if_unchanged";
	private static final String STATE_NAME = "name";
	private static final String STATE_ORIGINAL = "original";
	private static final String STATE_CHECKED = "checked";
	private static final String STATE_DIRTY = "dirty";
	private static final String STATE_DISCARD = "discard";
	private static final String STATE_LOADED = "loaded";

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final ArrayList<FolderAppsAdapter.Row> rows = new ArrayList<>();

	private EditText nameView;
	private ListView listView;
	private TextView toolbar;
	private AlertDialog confirmDialog;
	private List<String> originalKeys = new ArrayList<>();
	private long folderId = -1L;
	private boolean discardIfUnchanged;
	private boolean dirty;
	private boolean loaded;
	private boolean discarded;
	private boolean binding;
	private int generation;

	public static void start(
			Context context,
			long folderId,
			boolean discardIfUnchanged) {
		Intent intent = new Intent(context, FolderEditorActivity.class);
		intent.putExtra(EXTRA_ID, folderId);
		intent.putExtra(EXTRA_DISCARD, discardIfUnchanged);
		context.startActivity(intent);
	}

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		setContentView(R.layout.activity_folder_editor);
		BackgroundBlur.setBlurRadius(getWindow(),
				PieLauncherApp.getPrefs(this).getBackgroundBlurRadius());
		ToolbarBackground toolbarBackground = new ToolbarBackground(getResources());

		toolbar = findViewById(R.id.toolbar);
		toolbar.setOnClickListener(v -> finish());
		nameView = findViewById(R.id.name);
		listView = findViewById(R.id.apps);
		findViewById(R.id.delete_folder).setOnClickListener(v -> confirmDelete());

		Intent intent = getIntent();
		folderId = intent == null ? -1L : intent.getLongExtra(EXTRA_ID, -1L);
		discardIfUnchanged = intent != null &&
				intent.getBooleanExtra(EXTRA_DISCARD, false);

		nameView.addTextChangedListener(new TextWatcher() {
			@Override
			public void beforeTextChanged(CharSequence s, int start,
					int count, int after) {
			}

			@Override
			public void onTextChanged(CharSequence s, int start,
					int before, int count) {
			}

			@Override
			public void afterTextChanged(Editable s) {
				if (!binding) {
					dirty = true;
					discardIfUnchanged = false;
				}
			}
		});
		listView.setOnItemClickListener((parent, view, position, id) -> {
			dirty = true;
			discardIfUnchanged = false;
		});

		Window window = getWindow();
		SystemBars.addPaddingFromWindowInsets(toolbar, findViewById(R.id.content));
		SystemBars.setTransparentSystemBars(window);
		SystemBars.setNavigationBarColor(window,
				toolbarBackground.backgroundColor);

		if (state != null) {
			folderId = state.getLong(EXTRA_ID, folderId);
			discardIfUnchanged = state.getBoolean(STATE_DISCARD, discardIfUnchanged);
			dirty = state.getBoolean(STATE_DIRTY, false);
			originalKeys = state.getStringArrayList(STATE_ORIGINAL);
			if (originalKeys == null) {
				originalKeys = new ArrayList<>();
			}
			ArrayList<String> checked = state.getStringArrayList(STATE_CHECKED);
			bind(state.getString(STATE_NAME, ""),
					checked == null ? new HashSet<String>() : new HashSet<>(checked));
			loaded = state.getBoolean(STATE_LOADED, true);
			if (!loaded) {
				loadFolder();
			}
		} else if (folderId > 0L) {
			loadFolder();
		} else {
			finish();
		}
	}

	@Override
	protected void onSaveInstanceState(Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putLong(EXTRA_ID, folderId);
		outState.putBoolean(STATE_DISCARD, discardIfUnchanged);
		outState.putBoolean(STATE_DIRTY, dirty);
		outState.putBoolean(STATE_LOADED, loaded);
		outState.putString(STATE_NAME, nameView.getText().toString());
		outState.putStringArrayList(STATE_ORIGINAL, new ArrayList<>(originalKeys));
		outState.putStringArrayList(STATE_CHECKED, new ArrayList<>(checkedKeys()));
	}

	@Override
	protected void onPause() {
		if (confirmDialog != null && confirmDialog.isShowing()) {
			confirmDialog.dismiss();
		}
		if (!discarded) {
			if (isFinishing() && discardIfUnchanged && !dirty) {
				discarded = true;
				deleteAndPublish();
			} else if (loaded && dirty) {
				save();
			}
		}
		super.onPause();
	}

	@Override
	protected void onDestroy() {
		++generation;
		super.onDestroy();
	}

	private void loadFolder() {
		int load = ++generation;
		Context appContext = getApplicationContext();
		long id = folderId;
		PieLauncherApp.getDatabase(this).execute(() -> {
			Folder found = null;
			for (Folder folder : PieLauncherApp.getDatabase(appContext)
					.readFolders()) {
				if (folder.id == id) {
					found = folder;
					break;
				}
			}
			Folder folder = found;
			handler.post(() -> {
				if (load != generation || isFinishing() || loaded) {
					return;
				}
				if (folder == null) {
					finish();
					return;
				}
				originalKeys = new ArrayList<>(folder.itemKeys);
				bind(folder.name, new HashSet<>(folder.itemKeys));
				loaded = true;
			});
		});
	}

	private void bind(String name, Set<String> checked) {
		binding = true;
		nameView.setText(name);
		binding = false;
		toolbar.setText(discardIfUnchanged && !dirty
				? R.string.new_folder
				: R.string.edit_folder);
		rows.clear();
		for (Apps.AppIcon icon : PieLauncherApp.apps.apps.values()) {
			if (icon == null || icon.componentName == null ||
					Apps.isFolder(icon) || Apps.isShortcut(icon) ||
					PieLauncherApp.apps.isDrawerIcon(icon)) {
				continue;
			}
			String key = LauncherItemKey.flattenToString(
					this, icon.componentName, icon.userHandle);
			rows.add(new FolderAppsAdapter.Row(key, icon.label, icon.bitmap));
		}
		Locale locale = Locale.getDefault();
		Collections.sort(rows, (left, right) -> {
			String l = left.label == null ? "" : left.label;
			String r = right.label == null ? "" : right.label;
			return l.toLowerCase(locale).compareTo(r.toLowerCase(locale));
		});
		listView.setAdapter(new FolderAppsAdapter(this, rows));
		for (int i = 0; i < rows.size(); ++i) {
			if (checked.contains(rows.get(i).key)) {
				listView.setItemChecked(i, true);
			}
		}
	}

	private List<String> checkedKeys() {
		ArrayList<String> checked = new ArrayList<>();
		for (int i = 0; i < rows.size(); ++i) {
			if (listView.isItemChecked(i)) {
				checked.add(rows.get(i).key);
			}
		}
		return checked;
	}

	private void save() {
		if (folderId < 1L) {
			return;
		}
		String name = Folder.normalizeName(
				nameView.getText().toString(),
				getString(R.string.folder_default_name));
		ArrayList<String> displayed = new ArrayList<>();
		for (FolderAppsAdapter.Row row : rows) {
			displayed.add(row.key);
		}
		List<String> merged = Folder.mergeKeys(
				originalKeys, displayed, checkedKeys());
		originalKeys = new ArrayList<>(merged);
		dirty = false;
		long id = folderId;
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			Database database = PieLauncherApp.getDatabase(appContext);
			database.writeFolder(id, name, merged);
			List<Folder> all = database.readFolders();
			handler.post(() -> PieLauncherApp.apps.setFolders(appContext, all));
		});
	}

	private void confirmDelete() {
		confirmDialog = Dialog.newDialog(this)
				.setTitle(R.string.delete_folder)
				.setMessage(R.string.delete_folder_confirm)
				.setPositiveButton(R.string.delete_folder, (dialog, which) -> {
					discarded = true;
					dirty = false;
					discardIfUnchanged = false;
					deleteAndPublish();
					finish();
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
	}

	private void deleteAndPublish() {
		long id = folderId;
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			Database database = PieLauncherApp.getDatabase(appContext);
			database.deleteFolder(id);
			List<Folder> all = database.readFolders();
			handler.post(() -> PieLauncherApp.apps.setFolders(appContext, all));
		});
	}

}
