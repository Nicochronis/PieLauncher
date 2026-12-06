package de.markusfisch.android.pielauncher.activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.ListView;

import java.util.ArrayList;
import java.util.List;

import de.markusfisch.android.pielauncher.R;
import de.markusfisch.android.pielauncher.adapter.FoldersAdapter;
import de.markusfisch.android.pielauncher.app.PieLauncherApp;
import de.markusfisch.android.pielauncher.content.Database;
import de.markusfisch.android.pielauncher.content.Folder;
import de.markusfisch.android.pielauncher.content.LauncherItemKey;
import de.markusfisch.android.pielauncher.content.Apps;
import de.markusfisch.android.pielauncher.graphics.BackgroundBlur;
import de.markusfisch.android.pielauncher.graphics.FolderIcon;
import de.markusfisch.android.pielauncher.graphics.ToolbarBackground;
import de.markusfisch.android.pielauncher.view.SystemBars;
import de.markusfisch.android.pielauncher.widget.Dialog;

public class FoldersActivity extends Activity {
	private final Handler handler = new Handler(Looper.getMainLooper());

	private ToolbarBackground toolbarBackground;
	private ListView listView;
	private AlertDialog optionsDialog;
	private int generation;

	public static void start(Context context) {
		context.startActivity(new Intent(context, FoldersActivity.class));
	}

	@Override
	protected void onCreate(Bundle state) {
		super.onCreate(state);
		setContentView(R.layout.activity_folders);
		BackgroundBlur.setBlurRadius(getWindow(),
				PieLauncherApp.getPrefs(this).getBackgroundBlurRadius());
		toolbarBackground = new ToolbarBackground(getResources());
		View toolbar = findViewById(R.id.toolbar);
		toolbar.setOnClickListener(v -> finish());
		findViewById(R.id.new_folder).setOnClickListener(v -> createFolder());

		listView = findViewById(R.id.folders);
		listView.setEmptyView(findViewById(R.id.no_folders));
		listView.setOnItemClickListener((parent, view, position, id) -> {
			FoldersAdapter adapter = (FoldersAdapter) parent.getAdapter();
			FoldersAdapter.Row row = adapter == null
					? null : adapter.getItem(position);
			if (row != null) {
				showOptions(row.folder);
			}
		});

		Window window = getWindow();
		SystemBars.addPaddingFromWindowInsets(toolbar, findViewById(R.id.content));
		SystemBars.setTransparentSystemBars(window);
		SystemBars.setNavigationBarColor(window,
				toolbarBackground.backgroundColor);
	}

	@Override
	protected void onResume() {
		super.onResume();
		loadFolders();
	}

	@Override
	protected void onStop() {
		if (optionsDialog != null) {
			optionsDialog.dismiss();
			optionsDialog = null;
		}
		++generation;
		super.onStop();
	}

	private void loadFolders() {
		int load = ++generation;
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			List<Folder> folders = PieLauncherApp.getDatabase(appContext)
					.readFolders();
			handler.post(() -> {
				if (load != generation || isFinishing()) {
					return;
				}
				PieLauncherApp.apps.setFolders(appContext, folders);
				show(folders);
			});
		});
	}

	private void show(List<Folder> folders) {
		ArrayList<FoldersAdapter.Row> rows = new ArrayList<>();
		for (Folder folder : folders) {
			rows.add(new FoldersAdapter.Row(folder, preview(folder)));
		}
		listView.setAdapter(new FoldersAdapter(this, rows));
	}

	private Bitmap preview(Folder folder) {
		Apps.AppIcon icon = PieLauncherApp.apps.apps.get(new LauncherItemKey(
				Apps.folderComponentName(folder.id), null));
		if (icon != null && icon.bitmap != null) {
			return icon.bitmap;
		}
		ArrayList<Bitmap> icons = new ArrayList<>();
		for (String stored : folder.itemKeys) {
			LauncherItemKey key = LauncherItemKey.unflattenFromString(
					this, stored);
			if (key == null) {
				continue;
			}
			Apps.AppIcon app = PieLauncherApp.apps.apps.get(key);
			if (app != null && app.bitmap != null && !Apps.isFolder(app)) {
				icons.add(app.bitmap);
			}
		}
		return FolderIcon.create(icons).snapshot();
	}

	private void showOptions(Folder folder) {
		CharSequence[] items = new CharSequence[]{
				getString(R.string.rename_folder),
				getString(R.string.edit_folder),
				getString(R.string.delete_folder)
		};
		optionsDialog = Dialog.newDialog(this)
				.setTitle(folder.name)
				.setItems(items, (dialog, which) -> {
					switch (which) {
						case 0:
							renameFolder(folder);
							break;
						case 1:
							FolderEditorActivity.start(this, folder.id, false);
							break;
						case 2:
							confirmDelete(folder);
							break;
					}
				})
				.show();
		optionsDialog.setOnDismissListener(dialog -> optionsDialog = null);
	}

	private void renameFolder(Folder folder) {
		EditText input = new EditText(this);
		input.setSingleLine(true);
		input.setText(folder.name);
		input.setSelection(input.getText().length());
		int pad = Math.round(16f * getResources().getDisplayMetrics().density);
		input.setPadding(pad, pad, pad, pad);
		optionsDialog = Dialog.newDialog(this)
				.setTitle(R.string.rename_folder)
				.setView(input)
				.setPositiveButton(android.R.string.ok, (dialog, which) -> {
					String name = Folder.normalizeName(
							input.getText().toString(),
							getString(R.string.folder_default_name));
					writeFolder(folder.id, name, folder.itemKeys);
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show();
		optionsDialog.setOnDismissListener(dialog -> optionsDialog = null);
	}

	private void confirmDelete(Folder folder) {
		optionsDialog = Dialog.newDialog(this)
				.setTitle(R.string.delete_folder)
				.setMessage(R.string.delete_folder_confirm)
				.setPositiveButton(R.string.delete_folder, (dialog, which) ->
						deleteFolder(folder.id))
				.setNegativeButton(android.R.string.cancel, null)
				.show();
		optionsDialog.setOnDismissListener(dialog -> optionsDialog = null);
	}

	private void createFolder() {
		String name = getString(R.string.folder_default_name);
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			Database database = PieLauncherApp.getDatabase(appContext);
			Folder folder = database.writeFolder(
					-1L, name, new ArrayList<String>());
			List<Folder> all = database.readFolders();
			handler.post(() -> {
				PieLauncherApp.apps.setFolders(appContext, all);
				if (folder == null || isFinishing()) {
					return;
				}
				FolderEditorActivity.start(this, folder.id, true);
			});
		});
	}

	private void writeFolder(long id, String name, List<String> keys) {
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			Database database = PieLauncherApp.getDatabase(appContext);
			database.writeFolder(id, name, keys);
			List<Folder> all = database.readFolders();
			handler.post(() -> {
				PieLauncherApp.apps.setFolders(appContext, all);
				if (!isFinishing()) {
					show(all);
				}
			});
		});
	}

	private void deleteFolder(long id) {
		Context appContext = getApplicationContext();
		PieLauncherApp.getDatabase(this).execute(() -> {
			Database database = PieLauncherApp.getDatabase(appContext);
			database.deleteFolder(id);
			List<Folder> all = database.readFolders();
			handler.post(() -> {
				PieLauncherApp.apps.setFolders(appContext, all);
				if (!isFinishing()) {
					show(all);
				}
			});
		});
	}
}
