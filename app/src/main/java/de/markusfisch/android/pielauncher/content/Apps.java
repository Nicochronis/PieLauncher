package de.markusfisch.android.pielauncher.content;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.Base64;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import de.markusfisch.android.pielauncher.R;
import de.markusfisch.android.pielauncher.activity.HomeActivity;
import de.markusfisch.android.pielauncher.app.PieLauncherApp;
import de.markusfisch.android.pielauncher.graphics.CanvasPieMenu;
import de.markusfisch.android.pielauncher.graphics.Converter;
import de.markusfisch.android.pielauncher.graphics.FolderIcon;
import de.markusfisch.android.pielauncher.io.HiddenAppsStorage;
import de.markusfisch.android.pielauncher.io.MenuStorage;
import de.markusfisch.android.pielauncher.preference.Preferences;
import de.markusfisch.android.pielauncher.widget.Toaster;

public class Apps {
	public interface UpdateListener {
		void onUpdate();

		void onProfilesChanged();

		void onShowAllAppsOnResume();
	}

	public interface AppShortcutsListener {
		void onAppShortcuts(AppIcon app, List<AppIcon> shortcuts);
	}

	public static class AppIcon extends CanvasPieMenu.CanvasIcon {
		public final Rect hitRect = new Rect();
		public final String label;
		public final UserHandle userHandle;

		// Can't be final because apps can change their components
		// after indexing (e.g. when switching icons).
		public ComponentName componentName;

		// Non-null when this icon is a pinned shortcut (e.g. a PWA added to
		// the home screen from a browser) instead of an installed app. In
		// that case the item is launched with LauncherApps.startShortcut()
		// using these two values instead of starting a launcher activity.
		public String shortcutId;
		public String shortcutPackage;

		// Set for folders. The bitmap is the ring at rest; while the pie
		// highlights the slice the cylinder draws itself and turns.
		public FolderIcon.Cylinder cylinder;

		@Override
		public void draw(
				Canvas canvas,
				double iconSize,
				int centerX,
				int centerY) {
			if (cylinder != null) {
				int diameter = ((int) iconSize >> 1) << 1;
				if (diameter < 2) {
					return;
				}
				cylinder.draw(canvas, centerX, centerY, diameter,
						CanvasPieMenu.paint.getAlpha());
				return;
			}
			super.draw(canvas, iconSize, centerX, centerY);
		}

		AppIcon(ComponentName componentName,
				String label,
				Drawable icon,
				UserHandle userHandle) {
			super(Converter.getBitmapFromDrawable(icon));
			this.componentName = componentName;
			this.label = label;
			this.userHandle = userHandle;
		}

		AppIcon(ComponentName componentName,
				String label,
				Bitmap icon,
				UserHandle userHandle) {
			super(icon);
			this.componentName = componentName;
			this.label = label;
			this.userHandle = userHandle;
		}

		byte[] iconBytes;
		double frecencyScore;
		long frecencyUpdatedAt;
		// Search terms this app was launched from. Null if there are none.
		HashMap<String, SearchPick> searchPicks;
	}

	public static final String MENU_PRIMARY = "menu";
	public static final String MENU_SECONDARY = "menu_alt";
	// Synthetic package used for the ComponentName of pinned shortcuts so
	// they flow through the same maps, menus and persistence as apps while
	// never colliding with a real package (which would let a browser update
	// wipe its shortcuts via the package-based add/remove paths).
	public static final String SHORTCUT_PACKAGE =
			"de.markusfisch.android.pielauncher.shortcut";
	// Synthetic package for folders so they can sit in the same maps and
	// pie menus as apps without colliding with a real package.
	public static final String FOLDER_PACKAGE =
			"de.markusfisch.android.pielauncher.folder";
	public static final String ACTION_CONFIRM_PIN_SHORTCUT =
			"android.content.pm.action.CONFIRM_PIN_SHORTCUT";

	public final MenuItems menuPrimary = new MenuItems();
	public final MenuItems menuSecondary = new MenuItems();
	public final HiddenAppsStorage hiddenAppsStorage = new HiddenAppsStorage();
	public final AppSnapshot apps = new AppSnapshot();

	private static final int RECONCILED_MENU = 1;
	private static final int RETRY_PACKAGE = 2;
	// Stay under SQLite's default bound-parameter limit (999).
	private static final int MAX_PRIORITY_COMPONENTS = 500;

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final HashSet<LauncherItemKey> pendingPackageRetries =
			new HashSet<>();

	private final Set<LauncherItemKey> removedPinnedShortcuts = new HashSet<>();
	private List<Folder> folders = new ArrayList<>();

	private final AtomicBoolean cacheRestoreStarted = new AtomicBoolean();

	private UpdateListener updateListener;
	private String drawerPackageName;
	// True until the PackageManager index is published. The pie is drawn
	// from the cache while this is still set. Editing stays locked because
	// that index replaces the live menus and would drop an in-progress edit.
	private boolean indexing = false;
	// True until the first non-empty snapshot is published, or the index
	// finishes with nothing to show. This is what the loading tip tracks.
	private boolean awaitingContent = true;
	// Bumped on the database thread and applied on the main thread so a
	// cache post cannot overwrite a newer index result.
	private int publishGeneration;
	private int appliedGeneration;
	private boolean editingMenu;
	private boolean indexAfterEditing;
	private boolean menusRestored;

	public boolean isDrawerIcon(AppIcon icon) {
		return icon != null &&
				isDrawerPackageName(icon.componentName.getPackageName());
	}

	public boolean isDrawerPackageName(String packageName) {
		return drawerPackageName != null &&
				drawerPackageName.equals(packageName);
	}

	public UpdateListener getUpdateListener() {
		return updateListener;
	}

	public void setUpdateListener(UpdateListener listener) {
		updateListener = listener;
	}

	public void propagateUpdate() {
		if (updateListener != null) {
			updateListener.onUpdate();
		}
	}

	public void store(Context context) {
		if (!menusRestored) {
			return;
		}
		MenuStorage.store(context, MENU_PRIMARY, menuPrimary);
		MenuStorage.store(context, MENU_SECONDARY, menuSecondary);
		hiddenAppsStorage.store(context);
	}

	public static boolean isShortcut(AppIcon icon) {
		return icon != null && icon.shortcutId != null;
	}

	public static boolean isFolder(AppIcon icon) {
		return icon != null && icon.componentName != null &&
				FOLDER_PACKAGE.equals(icon.componentName.getPackageName());
	}

	public static long folderId(AppIcon icon) {
		if (!isFolder(icon)) {
			return -1L;
		}
		try {
			return Long.parseLong(icon.componentName.getClassName());
		} catch (NumberFormatException e) {
			return -1L;
		}
	}

	public static ComponentName folderComponentName(long id) {
		return new ComponentName(FOLDER_PACKAGE, Long.toString(id));
	}

	public static boolean isPinItemRequest(Intent intent) {
		return intent != null &&
				ACTION_CONFIRM_PIN_SHORTCUT.equals(intent.getAction());
	}

	public static ComponentName shortcutComponentName(
			String shortcutPackage,
			String shortcutId) {
		// The class part only needs to be a stable, unique token per
		// (owner, id); it's never decoded because both values are stored
		// next to the icon. URL-safe Base64 avoids the '/' and '#' that
		// ComponentName and LauncherItemKey use as separators.
		String token = Base64.encodeToString(
				(shortcutPackage + "\n" + shortcutId).getBytes(),
				Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
		return new ComponentName(SHORTCUT_PACKAGE, token);
	}

	// Handles the CONFIRM_PIN_SHORTCUT intent the system sends to the default
	// launcher when an app (a browser adding a PWA, for instance) wants to pin
	// a shortcut. Accepts the request, persists it and adds it to the drawer.
	public void acceptPinRequest(Context context, Intent intent) {
		// Keep the PinItemRequest reference out of this method so it can be
		// safely invoked on pre-O devices without tripping class verification.
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
				isPinItemRequest(intent)) {
			Context appContext = context.getApplicationContext();
			PieLauncherApp.getDatabase(appContext).execute(() ->
					acceptPinRequestApi26(appContext, intent));
		}
	}

	// Removes a pinned shortcut from the launcher completely.
	public void removePinnedShortcut(Context context, AppIcon icon) {
		if (!isShortcut(icon)) {
			return;
		}
		LauncherItemKey key = new LauncherItemKey(icon.componentName, icon.userHandle);
		removedPinnedShortcuts.add(key);
		PieLauncherApp.getDatabase(context).removePinnedShortcut(context, icon);
		apps.remove(key);
		menuPrimary.remove(icon);
		menuSecondary.remove(icon);
		store(context);
		propagateUpdate();
		Toaster.toast(context, context.getString(
				R.string.removed_from_home_screen, icon.label));
	}

	public void removePackageAsync(
			Context context,
			String packageName,
			UserHandle userHandle) {
		if (context == null || packageName == null) {
			return;
		}
		Context appContext = context.getApplicationContext();
		PieLauncherApp.getDatabase(context).execute(() -> {
			hiddenAppsStorage.removeAndStore(appContext, packageName);
			Database database = PieLauncherApp.getDatabase(appContext);
			database.removePackage(appContext, packageName, userHandle);
			List<Folder> defined = database.readFolders();
			handler.post(() -> {
				// Cancel a drag before removing icons so its backup cannot
				// put an uninstalled app back into the menu.
				if (editingMenu && updateListener != null) {
					updateListener.onProfilesChanged();
				}
				removePackageFromApps(apps, packageName, userHandle,
						true);
				removePackageFromPieMenu(menuPrimary, packageName,
						userHandle);
				removePackageFromPieMenu(menuSecondary, packageName,
						userHandle);
				// Rebuild folder icons from the pruned membership so an
				// uninstalled app disappears from the folder pie.
				setFolders(appContext, defined);
			});
		});
	}

	// Loads the app shortcuts (e.g. "New incognito tab") of the given app.
	// Only the default launcher may query them, so the list is empty
	// otherwise.
	public void loadAppShortcutsAsync(
			Context context,
			AppIcon app,
			AppShortcutsListener listener) {
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1 ||
				app == null || isShortcut(app) || isFolder(app)) {
			listener.onAppShortcuts(app, new ArrayList<>());
			return;
		}
		Context appContext = context.getApplicationContext();
		PieLauncherApp.getDatabase(context).execute(() -> {
			List<AppIcon> shortcuts = queryAppShortcuts(appContext, app);
			handler.post(() -> listener.onAppShortcuts(app, shortcuts));
		});
	}

	public void updateIconsAsync(Context context) {
		if (!indexAppsAsync(context)) {
			handler.postDelayed(() -> updateIconsAsync(context), 1000L);
		}
	}

	public void updatePackageAsync(
			Context context,
			String packageName,
			UserHandle userHandle) {
		if (!indexAppsAsync(context, packageName, userHandle)) {
			handler.postDelayed(() -> updatePackageAsync(
					context, packageName, userHandle), 1000L);
		}
	}

	public void refreshProfiles(Context context) {
		if (updateListener != null) {
			updateListener.onProfilesChanged();
		}
		removeLockedProfiles(context, apps, menuPrimary, menuSecondary);
		propagateUpdate();
		updateIconsAsync(context);
	}

	private static boolean removeLockedProfiles(
			Context context,
			Map<LauncherItemKey, AppIcon> allApps,
			MenuItems primary,
			MenuItems secondary) {
		Map<UserHandle, Boolean> lockedProfiles = new HashMap<>();
		Set<UserHandle> removed = new HashSet<>();
		Iterator<AppIcon> it = allApps.values().iterator();
		while (it.hasNext()) {
			AppIcon icon = it.next();
			Boolean locked = lockedProfiles.get(icon.userHandle);
			if (locked == null) {
				locked = AppLauncher.isPrivateProfileLocked(context, icon.userHandle);
				lockedProfiles.put(icon.userHandle, locked);
			}
			if (locked) {
				removed.add(icon.userHandle);
				it.remove();
			}
		}
		for (List<AppIcon> menu : Arrays.asList(primary, secondary)) {
			for (AppIcon icon : menu) {
				Boolean locked = lockedProfiles.get(icon.userHandle);
				if (locked == null) {
					locked = AppLauncher.isPrivateProfileLocked(context, icon.userHandle);
					lockedProfiles.put(icon.userHandle, locked);
				}
				if (locked) {
					removed.add(icon.userHandle);
				}
			}
		}
		for (UserHandle user : removed) {
			AppSnapshot.markUnavailable(allApps, user);
		}
		primary.hideProfiles(removed);
		secondary.hideProfiles(removed);
		return !removed.isEmpty();
	}

	public boolean isEmpty() {
		return apps.isEmpty();
	}

	public boolean isIndexing() {
		return indexing;
	}

	public boolean isVisiblyLoading() {
		return awaitingContent && apps.isEmpty();
	}

	// Runs on the database thread, ahead of the activity's index, so the
	// first frame can use cached icons. Caller must only invoke this after
	// credential storage is unlocked.
	public void warmFromCacheAsync(Context context) {
		Context appContext = context.getApplicationContext();
		PieLauncherApp.getDatabase(appContext).execute(() -> {
			hiddenAppsStorage.restore(appContext);
			HashSet<ComponentName> hideApps =
					hiddenAppsStorage.copyComponentNames();
			hideApps.add(new ComponentName(appContext, HomeActivity.class));
			restoreAppsFromCacheOnce(appContext, hideApps);
		});
	}

	public boolean beginMenuEdit() {
		// Kept locked for the whole index, including after the cache is
		// visible. The in-flight index replaces menuPrimary/menuSecondary
		// when it finishes, which would discard an edit of the cached pie.
		if (indexing) {
			return false;
		}
		editingMenu = true;
		return true;
	}

	public void endMenuEdit(Context context) {
		editingMenu = false;
		if (indexAfterEditing) {
			indexAfterEditing = false;
			Context appContext = context.getApplicationContext();
			handler.post(() -> updateIconsAsync(appContext));
		}
	}

	public boolean indexAppsAsync(Context context) {
		return indexAppsAsync(context, null, null);
	}

	public boolean indexAppsAsync(Context context,
			String packageNameRestriction,
			UserHandle userHandleRestriction) {
		if (editingMenu) {
			indexAfterEditing = true;
			return true;
		}
		if (indexing) {
			return false;
		}
		indexing = true;
		AppSnapshot newApps = new AppSnapshot();
		// If apps haven't been indexed yet, a partial index would restore
		// the menu against a near-empty map, causing all stored entries to
		// be silently dropped. Fall back to a full index in that case.
		final String packageRestriction =
				packageNameRestriction != null && !apps.isEmpty()
						? packageNameRestriction
						: null;
		final UserHandle userRestriction = packageRestriction != null
				? userHandleRestriction
				: null;
		AppSnapshot oldApps = new AppSnapshot(apps);
		if (packageRestriction != null) {
			// Unchanged icons stay owned by the UI thread.
			newApps.putAll(oldApps);
			newApps.unavailableProfiles.addAll(oldApps.unavailableProfiles);
			removePackageFromApps(newApps, packageRestriction, userRestriction,
					false);
			// No need to call removePackageFromPieMenu() because the
			// menu will be re-created by getPrimaryMenu() after indexing.
		}
		PieLauncherApp.getDatabase(context).execute(() -> {
			hiddenAppsStorage.restore(context);
			HashSet<ComponentName> hideApps = hiddenAppsStorage.copyComponentNames();
			hideApps.add(new ComponentName(context, HomeActivity.class));
			Map<LauncherItemKey, AppIcon> oldPackageApps =
					getPackageApps(oldApps, packageRestriction, userRestriction);
			List<Folder> definedFolders =
					PieLauncherApp.getDatabase(context).readFolders();
			if (packageRestriction == null) {
				// No-op when Application.onCreate already restored the cache
				// on this same executor, which is what keeps the posts ordered
				// ahead of the full index below. Folders are injected inside
				// that restore, including the pie-first pass.
				restoreAppsFromCacheOnce(context, hideApps);
			}
			indexApps(context,
					packageRestriction,
					userRestriction,
					hideApps,
					newApps);
			injectPinnedShortcuts(context, newApps, hideApps);
			int reconciliation = reconcileChangedPackage(
					newApps,
					oldPackageApps,
					packageRestriction,
					userRestriction);
			Database database = PieLauncherApp.getDatabase(context);
			Map<LauncherItemKey, AppIcon> newIcons = new HashMap<>();
			for (Map.Entry<LauncherItemKey, AppIcon> entry : newApps.entrySet()) {
				if (entry.getValue() != oldApps.get(entry.getKey())) {
					newIcons.put(entry.getKey(), entry.getValue());
				}
			}
			database.restoreFrecency(context, newIcons);
			database.restoreSearchPicks(context, newIcons);
			// Folder icons have to be in the map before menus are rebuilt.
			// restoreMenu skips keys it cannot resolve, and the next save
			// of that menu would drop those pie entries for good.
			injectFolders(context, newApps, definedFolders);
			Menus menus = compileMenus(context, newApps);
			removeObsoletePackageKeys(newApps, oldPackageApps,
					packageRestriction);
			if ((reconciliation & RECONCILED_MENU) != 0) {
				MenuStorage.store(context, MENU_PRIMARY, menus.primary);
				MenuStorage.store(context, MENU_SECONDARY, menus.secondary);
			}
			if (packageRestriction == null) {
				database.replaceAllApps(context, newApps);
			} else {
				database.replacePackage(context,
						packageRestriction,
						userRestriction,
						newApps);
			}
			postSnapshot(context, newApps, menus, definedFolders, true);
			if ((reconciliation & RETRY_PACKAGE) != 0) {
				handler.postDelayed(() -> updatePackageAsync(context,
						packageRestriction, userRestriction), 1000L);
			}
		});
		return true;
	}

	private static Map<LauncherItemKey, AppIcon> getPackageApps(
			Map<LauncherItemKey, AppIcon> allApps,
			String packageName,
			UserHandle userHandle) {
		Map<LauncherItemKey, AppIcon> packageApps = new HashMap<>();
		if (packageName == null) {
			return packageApps;
		}
		for (Map.Entry<LauncherItemKey, AppIcon> entry : allApps.entrySet()) {
			AppIcon icon = entry.getValue();
			if (packageName.equals(icon.componentName.getPackageName()) &&
					(userHandle == null || userHandle.equals(icon.userHandle))) {
				packageApps.put(entry.getKey(), icon);
			}
		}
		return packageApps;
	}

	private int reconcileChangedPackage(
			Map<LauncherItemKey, AppIcon> allApps,
			Map<LauncherItemKey, AppIcon> oldPackageApps,
			String packageName, UserHandle userHandle) {
		if (packageName == null || oldPackageApps.isEmpty()) {
			return 0;
		}
		LauncherItemKey retryKey = new LauncherItemKey(
				new ComponentName(packageName, ""), userHandle);
		Map<LauncherItemKey, AppIcon> newPackageApps = getPackageApps(
				allApps, packageName, userHandle);
		if (newPackageApps.isEmpty()) {
			// Alias switches may briefly leave no launcher alias enabled.
			if (pendingPackageRetries.add(retryKey)) {
				allApps.putAll(oldPackageApps);
				return RETRY_PACKAGE;
			}
			pendingPackageRetries.remove(retryKey);
			return 0;
		}
		pendingPackageRetries.remove(retryKey);
		if (oldPackageApps.size() != 1 || newPackageApps.size() != 1) {
			return 0;
		}
		Map.Entry<LauncherItemKey, AppIcon> oldEntry =
				oldPackageApps.entrySet().iterator().next();
		Map.Entry<LauncherItemKey, AppIcon> newEntry =
				newPackageApps.entrySet().iterator().next();
		if (oldEntry.getKey().equals(newEntry.getKey())) {
			return 0;
		}
		// Let menu restoration resolve the persisted old alias to the new one.
		allApps.put(oldEntry.getKey(), newEntry.getValue());
		return RECONCILED_MENU;
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.O)
	private void acceptPinRequestApi26(Context context, Intent intent) {
		LauncherApps la = AppLauncher.getLauncherApps(context);
		if (la == null) {
			return;
		}
		LauncherApps.PinItemRequest request;
		try {
			request = la.getPinItemRequest(intent);
		} catch (Exception e) {
			return;
		}
		if (request == null ||
				request.getRequestType() !=
						LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT ||
				!request.isValid()) {
			return;
		}
		ShortcutInfo info = request.getShortcutInfo();
		if (info == null) {
			return;
		}
		AppIcon icon = buildShortcutIcon(context, la, info);
		// Only accept the pin once we can actually represent it, so a request
		// we can't render isn't silently accepted and then lost.
		if (icon == null || !request.accept()) {
			return;
		}
		// Persist first so the shortcut survives even if an index that is
		// already running clears the map before the next one re-injects it.
		PieLauncherApp.getDatabase(context).storePinnedShortcut(context, icon);
		handler.post(() -> {
			LauncherItemKey key = new LauncherItemKey(icon.componentName, icon.userHandle);
			removedPinnedShortcuts.remove(key);
			if (AppLauncher.isPrivateProfileLocked(context, icon.userHandle)) {
				return;
			}
			apps.put(key, icon);
			if (isIndexing()) {
				// An index already queued before this UI update may omit the
				// shortcut, so inject it again after that index finishes.
				updateIconsAsync(context);
			}
			propagateUpdate();
			Toaster.toast(context, context.getString(
					R.string.added_to_home_screen, icon.label));
		});
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.N_MR1)
	private static List<AppIcon> queryAppShortcuts(
			Context context,
			AppIcon app) {
		ArrayList<AppIcon> shortcuts = new ArrayList<>();
		LauncherApps la = AppLauncher.getLauncherApps(context);
		if (la == null || !la.hasShortcutHostPermission()) {
			return shortcuts;
		}
		LauncherApps.ShortcutQuery query = new LauncherApps.ShortcutQuery();
		query.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC |
				LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST);
		query.setPackage(app.componentName.getPackageName());
		query.setActivity(app.componentName);
		List<ShortcutInfo> infos;
		try {
			infos = la.getShortcuts(query, app.userHandle);
		} catch (SecurityException | IllegalStateException e) {
			// The profile may be locked.
			return shortcuts;
		}
		if (infos == null) {
			return shortcuts;
		}
		// List manifest shortcuts first, like the system launcher does.
		infos = new ArrayList<>(infos);
		Collections.sort(infos, (left, right) -> {
			if (left.isDeclaredInManifest() != right.isDeclaredInManifest()) {
				return left.isDeclaredInManifest() ? -1 : 1;
			}
			return Integer.compare(left.getRank(), right.getRank());
		});
		// Some apps publish the same shortcut as manifest and as dynamic
		// shortcut, so skip labels that are listed already.
		HashSet<String> labels = new HashSet<>();
		for (ShortcutInfo info : infos) {
			if (!info.isEnabled()) {
				continue;
			}
			AppIcon icon = buildShortcutIcon(context, la, info);
			if (icon == null || !labels.add(icon.label)) {
				continue;
			}
			shortcuts.add(icon);
		}
		return shortcuts;
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.N_MR1)
	private static AppIcon buildShortcutIcon(
			Context context,
			LauncherApps la,
			ShortcutInfo info) {
		String shortcutPackage = info.getPackage();
		String shortcutId = info.getId();
		CharSequence label = info.getShortLabel();
		if (label == null || label.length() < 1) {
			label = info.getLongLabel();
		}
		if (label == null || label.length() < 1) {
			label = shortcutPackage;
		}
		Drawable drawable = null;
		try {
			drawable = la.getShortcutIconDrawable(info,
					context.getResources().getDisplayMetrics().densityDpi);
		} catch (Exception e) {
			// Fall through to the owning app's icon.
		}
		if (drawable == null) {
			try {
				drawable = context.getPackageManager()
						.getApplicationIcon(shortcutPackage);
			} catch (PackageManager.NameNotFoundException e) {
				return null;
			}
		}
		Bitmap bitmap = Converter.getBitmapFromDrawable(drawable);
		if (bitmap == null) {
			return null;
		}
		AppIcon icon = new AppIcon(
				shortcutComponentName(shortcutPackage, shortcutId),
				label.toString(),
				bitmap,
				info.getUserHandle());
		icon.shortcutPackage = shortcutPackage;
		icon.shortcutId = shortcutId;
		return icon;
	}

	private void injectPinnedShortcuts(
			Context context,
			Map<LauncherItemKey, AppIcon> allApps,
			Set<ComponentName> hideApps) {
		PieLauncherApp.getDatabase(context).restorePinnedShortcuts(
				context, allApps);
		if (hideApps != null) {
			removeApps(allApps, hideApps);
		}
	}

	private static void removeObsoletePackageKeys(
			Map<LauncherItemKey, AppIcon> allApps,
			Map<LauncherItemKey, AppIcon> oldPackageApps,
			String packageName) {
		if (packageName == null) {
			return;
		}
		for (LauncherItemKey key : oldPackageApps.keySet()) {
			AppIcon icon = allApps.get(key);
			if (icon != null && !key.componentName.equals(icon.componentName)) {
				allApps.remove(key);
			}
		}
	}

	private void restoreAppsFromCacheOnce(
			Context context,
			HashSet<ComponentName> hideApps) {
		if (!cacheRestoreStarted.compareAndSet(false, true)) {
			return;
		}
		restoreAppsFromCache(context, hideApps);
	}

	private void restoreAppsFromCache(
			Context context,
			HashSet<ComponentName> hideApps) {
		Database database = PieLauncherApp.getDatabase(context);
		List<Folder> definedFolders = database.readFolders();
		HashSet<String> pieComponents = new HashSet<>();
		database.collectMenuComponentNames(MENU_PRIMARY, pieComponents);
		database.collectMenuComponentNames(MENU_SECONDARY, pieComponents);
		// Folder slices are not rows in the app cache. Pull their member
		// apps into the first pass so the ring can be drawn immediately.
		addFolderComponents(definedFolders, pieComponents);
		boolean prioritize = !pieComponents.isEmpty() &&
				pieComponents.size() <= MAX_PRIORITY_COMPONENTS;
		AppSnapshot cached = new AppSnapshot();
		// AppIcon does not define equals, so this matches the published
		// instances. A launch may be writing those from the main thread.
		HashSet<AppIcon> published = new HashSet<>();
		if (prioritize) {
			loadCachedApps(database, context, cached, pieComponents, false);
			removeApps(cached, hideApps);
			injectFolders(context, cached, definedFolders);
			database.restoreFrecency(context, cached);
			database.restoreSearchPicks(context, cached);
			// Defaults would be built from this partial map and then stored,
			// replacing the user's menu. Only the full cache may do that.
			Menus pieMenus = compileMenus(context, cached, false);
			if (hasVisiblePieIcon(pieMenus)) {
				published.addAll(cached.values());
				// Copy before posting. updateApps mutates the posted snapshot
				// on the main thread while this thread keeps reading.
				AppSnapshot rest = new AppSnapshot(cached);
				postSnapshot(context, cached, pieMenus, definedFolders, false);
				cached = rest;
			}
		}
		int alreadyLoaded = cached.size();
		// The pie is already posted. Decode the rest of the drawer below
		// the UI thread so that first frame is not stuck behind it.
		boolean yieldToUi = !published.isEmpty();
		int previousPriority = yieldToUi
				? Process.getThreadPriority(Process.myTid())
				: 0;
		if (yieldToUi) {
			Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
		}
		try {
			loadCachedApps(database, context, cached,
					prioritize ? pieComponents : null,
					prioritize);
		} finally {
			if (yieldToUi) {
				Process.setThreadPriority(previousPriority);
			}
		}
		removeApps(cached, hideApps);
		injectFolders(context, cached, definedFolders);
		if (cached.isEmpty() ||
				(!published.isEmpty() && cached.size() == alreadyLoaded)) {
			// Nothing new to draw. An empty cache leaves the tip up until
			// the full index publishes. Folder icons added above still
			// count as new when the pie-first pass had none.
			return;
		}
		database.restoreFrecency(context, cached,
				published.isEmpty() ? null : published);
		database.restoreSearchPicks(context, cached,
				published.isEmpty() ? null : published);
		postSnapshot(context, cached, compileMenus(context, cached, true),
				definedFolders, false);
	}

	private static void addFolderComponents(
			List<Folder> definedFolders,
			Set<String> components) {
		if (definedFolders == null) {
			return;
		}
		for (int i = 0, n = definedFolders.size(); i < n; ++i) {
			Folder folder = definedFolders.get(i);
			components.add(folderComponentName(folder.id).flattenToString());
			List<String> keys = folder.itemKeys;
			for (int k = 0, kn = keys.size(); k < kn; ++k) {
				String flattened = componentFlattenFromItemKey(keys.get(k));
				if (flattened != null) {
					components.add(flattened);
				}
			}
		}
	}

	private static String componentFlattenFromItemKey(String itemKey) {
		if (itemKey == null || itemKey.length() == 0) {
			return null;
		}
		int sep = itemKey.indexOf('#');
		String flattened = sep < 0 ? itemKey : itemKey.substring(0, sep);
		return ComponentName.unflattenFromString(flattened) != null
				? flattened
				: null;
	}

	private boolean hasVisiblePieIcon(Menus menus) {
		return hasVisiblePieIcon(menus.primary) ||
				hasVisiblePieIcon(menus.secondary);
	}

	private boolean hasVisiblePieIcon(List<AppIcon> menu) {
		for (int i = 0, size = menu.size(); i < size; ++i) {
			if (!isDrawerIcon(menu.get(i))) {
				return true;
			}
		}
		return false;
	}

	private static void loadCachedApps(
			Database database,
			Context context,
			Map<LauncherItemKey, AppIcon> apps,
			Set<String> componentNames,
			boolean excludeComponents) {
		database.readCachedApps(context, apps, componentNames,
				excludeComponents);
		database.restorePinnedShortcuts(context, apps, componentNames,
				excludeComponents);
	}

	private void postSnapshot(
			Context context,
			AppSnapshot snapshot,
			Menus menus,
			List<Folder> definedFolders,
			boolean done) {
		int generation = ++publishGeneration;
		handler.post(() -> {
			if (generation < appliedGeneration) {
				return;
			}
			appliedGeneration = generation;
			if (definedFolders != null) {
				folders = definedFolders;
			}
			updateApps(context, snapshot, menus, done);
		});
	}

	private Menus compileMenus(
			Context context,
			Map<LauncherItemKey, AppIcon> newApps) {
		return compileMenus(context, newApps, true);
	}

	private Menus compileMenus(
			Context context,
			Map<LauncherItemKey, AppIcon> newApps,
			boolean allowDefaults) {
		return new Menus(
				getPrimaryMenu(context, newApps,
						PieLauncherApp.getPrefs(context).openListWith() ==
								Preferences.OPEN_LIST_WITH_ICON,
						allowDefaults),
				getSecondaryMenu(context, newApps, allowDefaults));
	}

	private void updateApps(
			Context context,
			AppSnapshot newApps,
			Menus menus,
			boolean done) {
		// A profile may have been locked after the worker read its apps.
		boolean profilesChanged = removeLockedProfiles(context, newApps,
				menus.primary, menus.secondary);
		for (UserHandle user : newApps.unavailableProfiles) {
			if (!apps.unavailableProfiles.contains(user) &&
					AppLauncher.isPrivateProfileLocked(context, user)) {
				profilesChanged = true;
			}
		}
		if (profilesChanged && updateListener != null) {
			updateListener.onProfilesChanged();
		}
		// A queued database deletion may be newer than this index result.
		newApps.keySet().removeAll(removedPinnedShortcuts);
		menus.primary.removeKeys(removedPinnedShortcuts);
		menus.secondary.removeKeys(removedPinnedShortcuts);
		// Preserve launches made while indexing or while writes were queued.
		for (Map.Entry<LauncherItemKey, AppIcon> entry : newApps.entrySet()) {
			mergeUsage(entry.getValue(), apps.get(entry.getKey()));
		}
		apps.replaceWith(newApps);
		menuPrimary.replaceWith(menus.primary);
		menuSecondary.replaceWith(menus.secondary);
		menusRestored = true;
		if (done || !apps.isEmpty()) {
			awaitingContent = false;
		}
		if (done) {
			indexing = false;
			removedPinnedShortcuts.clear();
		}
		propagateUpdate();
	}

	private static void mergeUsage(AppIcon target, AppIcon source) {
		if (source == null || source == target) {
			return;
		}
		if (source.frecencyUpdatedAt > target.frecencyUpdatedAt ||
				(source.frecencyUpdatedAt == target.frecencyUpdatedAt &&
						source.frecencyScore > target.frecencyScore)) {
			target.frecencyScore = source.frecencyScore;
			target.frecencyUpdatedAt = source.frecencyUpdatedAt;
		}
		if (source.searchPicks == null) {
			return;
		}
		if (target.searchPicks == null) {
			target.searchPicks = new HashMap<>();
		}
		for (Map.Entry<String, SearchPick> entry : source.searchPicks.entrySet()) {
			SearchPick pick = entry.getValue();
			SearchPick restored = target.searchPicks.get(entry.getKey());
			if (restored == null || pick.updatedAt > restored.updatedAt ||
					(pick.updatedAt == restored.updatedAt && pick.score > restored.score)) {
				target.searchPicks.put(entry.getKey(),
						new SearchPick(pick.score, pick.updatedAt));
			}
		}
	}

	private static class Menus {
		final MenuItems primary;
		final MenuItems secondary;

		Menus(MenuItems primary, MenuItems secondary) {
			this.primary = primary;
			this.secondary = secondary;
		}
	}

	private static void removeApps(
			Map<LauncherItemKey, AppIcon> allApps,
			Set<ComponentName> componentNames) {
		Iterator<Map.Entry<LauncherItemKey, AppIcon>> it =
				allApps.entrySet().iterator();
		while (it.hasNext()) {
			if (componentNames.contains(it.next().getValue().componentName)) {
				it.remove();
			}
		}
	}

	private void indexApps(
			Context context,
			String packageNameRestriction,
			UserHandle userHandleRestriction,
			HashSet<ComponentName> hideApps,
			Map<LauncherItemKey, AppIcon> allApps) {
		PackageManager pm = context.getPackageManager();
		PieLauncherApp.iconPack.selectPack(pm,
				PieLauncherApp.getPrefs(context).getIconPack());
		PieLauncherApp.iconPack.restoreMappings(context);
		if (AppLauncher.HAS_LAUNCHER_APP) {
			indexProfilesApps(
					context,
					AppLauncher.getLauncherApps(context),
					AppLauncher.getUserManager(context),
					allApps,
					packageNameRestriction,
					userHandleRestriction,
					hideApps);
			if (!allApps.isEmpty()) {
				return;
			}
			// Fall through if no apps were loaded (can happen on some
			// Android distributions where AppLauncher.getActivityList() fails).
		}
		indexIntentsApps(pm, allApps, packageNameRestriction, hideApps);
	}

	private static void indexIntentsApps(
			PackageManager pm,
			Map<LauncherItemKey, AppIcon> allApps,
			String packageNameRestriction,
			Set<ComponentName> hideApps) {
		Intent intent = new Intent(Intent.ACTION_MAIN, null);
		intent.addCategory(Intent.CATEGORY_LAUNCHER);
		if (packageNameRestriction != null) {
			intent.setPackage(packageNameRestriction);
		}
		List<ResolveInfo> activities = pm.queryIntentActivities(intent, 0);
		for (ResolveInfo info : activities) {
			ComponentName componentName = getComponentName(info.activityInfo);
			if (hideApps.contains(componentName)) {
				continue;
			}
			Drawable icon = PieLauncherApp.iconPack.getIcon(componentName);
			if (icon == null) {
				icon = info.loadIcon(pm);
			}
			addApp(allApps,
					componentName,
					info.loadLabel(pm).toString(),
					icon,
					null);
		}
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static void indexProfilesApps(
			Context context,
			LauncherApps la,
			UserManager um,
			Map<LauncherItemKey, AppIcon> allApps,
			String packageNameRestriction,
			UserHandle userHandleRestriction,
			Set<ComponentName> hideApps) {
		List<UserHandle> profiles;
		if (packageNameRestriction != null && userHandleRestriction != null) {
			profiles = Collections.singletonList(userHandleRestriction);
		} else {
			profiles = AppLauncher.getProfiles(um);
		}
		if (la == null || profiles.isEmpty()) {
			return;
		}
		// If packageNameRestriction == null and userHandleRestriction != null
		// apps was cleared and all profiles will be indexed.
		for (UserHandle profile : profiles) {
			if (AppLauncher.isPrivateProfileLocked(context, profile)) {
				AppSnapshot.markUnavailable(allApps, profile);
				continue;
			}
			// A partial index cannot make a previously incomplete profile complete.
			for (LauncherActivityInfo info :
					AppLauncher.getActivityList(la, packageNameRestriction, profile)) {
				ComponentName componentName = info.getComponentName();
				if (hideApps.contains(componentName)) {
					continue;
				}
				Drawable icon = PieLauncherApp.iconPack.getIcon(componentName);
				if (icon == null &&
						(icon = getBadgedIcon(info)) == null) {
					continue;
				}
				addApp(allApps,
						componentName,
						info.getLabel().toString(),
						icon,
						profile);
			}
		}
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.LOLLIPOP)
	private static Drawable getBadgedIcon(LauncherActivityInfo info) {
		// According to Vitals, `getBadgedIcon()` can throw a NPE
		// for some unknown reason. Let's try `getIcon()` then.
		try {
			return info.getBadgedIcon(0);
		} catch (Exception e) {
			try {
				return info.getIcon(0);
			} catch (Exception e2) {
				return null;
			}
		}
	}

	private static AppIcon addApp(
			Map<LauncherItemKey, AppIcon> allApps,
			ComponentName componentName,
			String label,
			Drawable icon,
			UserHandle userHandle) {
		AppIcon appIcon = new AppIcon(componentName, label, icon, userHandle);
		allApps.put(new LauncherItemKey(componentName, userHandle), appIcon);
		return appIcon;
	}

	private MenuItems getPrimaryMenu(Context context,
			Map<LauncherItemKey, AppIcon> allApps,
			boolean useDrawerIcon,
			boolean allowDefaults) {
		AppIcon drawerIcon = useDrawerIcon
				? addDrawerIcon(context, allApps)
				: null;
		MenuItems menu = MenuStorage.restore(context,
				MENU_PRIMARY, allApps);
		if (drawerIcon != null) {
			if (!menu.contains(drawerIcon)) {
				menu.add(0, drawerIcon);
			}
			removePackageFromApps(allApps, drawerPackageName, null, false);
		} else {
			drawerPackageName = null;
		}
		if (allowDefaults && menu.isEmpty() && !menu.hasUnavailableItems()) {
			MenuDefaults.createInitialMenu(menu, allApps,
					context.getPackageManager());
			MenuStorage.store(context, MENU_PRIMARY, menu);
		}
		return menu;
	}

	private MenuItems getSecondaryMenu(
			Context context,
			Map<LauncherItemKey, AppIcon> allApps,
			boolean allowDefaults) {
		MenuItems menu = MenuStorage.restore(context,
				MENU_SECONDARY, allApps);
		if (allowDefaults && menu.isEmpty() && !menu.hasUnavailableItems()) {
			// Just add a few apps so users aren't confused by an empty menu.
			MenuDefaults.createMenuForPopularApps(menu, allApps, 4);
			MenuStorage.store(context, MENU_SECONDARY, menu);
		}
		return menu;
	}

	private AppIcon addDrawerIcon(
			Context context,
			Map<LauncherItemKey, AppIcon> allApps) {
		String appPackageName = context.getPackageName();
		drawerPackageName = appPackageName + ".drawer";
		ComponentName componentName = new ComponentName(
				drawerPackageName, "Drawer");
		Drawable icon = PieLauncherApp.iconPack.getIcon(componentName);
		if (icon == null) {
			icon = Converter.getDrawable(
					context.getResources(), R.drawable.ic_drawer);
		}
		// The second cache pass compiles the menu again. Reuse the icon
		// already published so that pass does not swap the instance under
		// an open pie.
		LauncherItemKey key = new LauncherItemKey(componentName, null);
		AppIcon existing = allApps.get(key);
		if (existing != null) {
			return existing;
		}
		return addApp(allApps,
				componentName,
				"Drawer",
				icon,
				null);
	}

	public static ComponentName getComponentName(ActivityInfo info) {
		return new ComponentName(info.packageName, info.name);
	}

	private static void removePackageFromApps(
			Map<LauncherItemKey, AppIcon> allApps,
			String packageName,
			UserHandle userHandle,
			boolean includeShortcuts) {
		Iterator<Map.Entry<LauncherItemKey, AppIcon>> it =
				allApps.entrySet().iterator();
		while (it.hasNext()) {
			AppIcon appIcon = it.next().getValue();
			if (isPackageMatch(appIcon, packageName, includeShortcuts) &&
					(userHandle == null || userHandle.equals(appIcon.userHandle))) {
				it.remove();
			}
		}
	}

	private void removePackageFromPieMenu(
			List<AppIcon> icons,
			String packageName,
			UserHandle userHandle) {
		Iterator<AppIcon> it = icons.iterator();
		while (it.hasNext()) {
			AppIcon appIcon = it.next();
			if (isPackageMatch(appIcon, packageName, true) &&
					(userHandle == null || userHandle.equals(appIcon.userHandle))) {
				it.remove();
			}
		}
	}

	public List<AppIcon> iconsForFolder(Context context, long id) {
		List<AppIcon> icons = new ArrayList<>();
		Folder folder = folderById(id);
		if (folder == null || context == null) {
			return icons;
		}
		HashSet<LauncherItemKey> seen = new HashSet<>();
		for (String stored : folder.itemKeys) {
			LauncherItemKey key = LauncherItemKey.unflattenFromString(
					context, stored);
			if (key == null || !seen.add(key)) {
				continue;
			}
			AppIcon icon = apps.get(key);
			if (icon == null || isFolder(icon)) {
				continue;
			}
			icons.add(icon);
		}
		return icons;
	}

	// Folders for the drawer. Matching names stay in folder order and the
	// caller places the whole group above apps.
	public List<AppIcon> folderIconsForQuery(Context context, String query) {
		List<AppIcon> list = new ArrayList<>();
		if (context == null || folders.isEmpty()) {
			return list;
		}
		Preferences prefs = PieLauncherApp.getPrefs(context);
		String text = query == null
				? ""
				: query.trim().toLowerCase(Locale.getDefault());
		boolean searching = text.length() > 0;
		Set<AppIcon> excluded = null;
		if (!searching) {
			switch (prefs.excludePie()) {
				case Preferences.EXCLUDE_PIE_ALL:
					excluded = new HashSet<>(menuSecondary);
					excluded.addAll(menuPrimary);
					break;
				case Preferences.EXCLUDE_PIE_PRIMARY:
					excluded = new HashSet<>(menuPrimary);
					break;
				default:
					break;
			}
		}
		int strategy = prefs.getSearchStrictness();
		for (Folder folder : folders) {
			AppIcon icon = apps.get(new LauncherItemKey(
					folderComponentName(folder.id), null));
			if (icon == null ||
					(excluded != null && excluded.contains(icon))) {
				continue;
			}
			if (searching && !folderNameMatches(icon.label, text, strategy)) {
				continue;
			}
			list.add(icon);
		}
		return list;
	}

	public void setFolders(Context context, List<Folder> next) {
		folders = next == null ? new ArrayList<Folder>() : next;
		boolean removed = rebuildFolderIcons(context);
		if (removed && menusRestored) {
			store(context);
		}
		propagateUpdate();
	}

	private Folder folderById(long id) {
		for (Folder folder : folders) {
			if (folder.id == id) {
				return folder;
			}
		}
		return null;
	}

	private static boolean folderNameMatches(
			String label,
			String query,
			int strategy) {
		if (label == null) {
			return false;
		}
		String subject = label.toLowerCase(Locale.getDefault());
		switch (strategy) {
			case Preferences.SEARCH_STRICTNESS_STARTS_WITH:
				return subject.startsWith(query);
			case Preferences.SEARCH_STRICTNESS_CONTAINS:
				return subject.contains(query);
			case Preferences.SEARCH_STRICTNESS_HAMMING:
			default:
				if (subject.contains(query)) {
					return true;
				}
				int length = Math.min(subject.length(), query.length());
				return length > 0 && AppSearch.hammingDistance(
						subject, query, length) <= (length >> 1);
		}
	}

	private boolean rebuildFolderIcons(Context context) {
		Set<ComponentName> live = new HashSet<>();
		for (Folder folder : folders) {
			AppIcon icon = createFolderIcon(context, folder, apps);
			live.add(icon.componentName);
			apps.put(new LauncherItemKey(icon.componentName, null), icon);
			replaceFolderInMenu(menuPrimary, icon);
			replaceFolderInMenu(menuSecondary, icon);
		}
		boolean removed = removeStaleFolders(menuPrimary, live);
		removed |= removeStaleFolders(menuSecondary, live);
		Iterator<Map.Entry<LauncherItemKey, AppIcon>> it =
				apps.entrySet().iterator();
		while (it.hasNext()) {
			AppIcon icon = it.next().getValue();
			if (isFolder(icon) && !live.contains(icon.componentName)) {
				it.remove();
			}
		}
		return removed;
	}

	private static void injectFolders(
			Context context,
			Map<LauncherItemKey, AppIcon> allApps,
			List<Folder> defined) {
		Iterator<Map.Entry<LauncherItemKey, AppIcon>> it =
				allApps.entrySet().iterator();
		while (it.hasNext()) {
			if (isFolder(it.next().getValue())) {
				it.remove();
			}
		}
		if (defined == null) {
			return;
		}
		for (Folder folder : defined) {
			AppIcon icon = createFolderIcon(context, folder, allApps);
			allApps.put(new LauncherItemKey(icon.componentName, null), icon);
		}
	}

	private static AppIcon createFolderIcon(
			Context context,
			Folder folder,
			Map<LauncherItemKey, AppIcon> allApps) {
		List<Bitmap> preview = new ArrayList<>();
		for (String stored : folder.itemKeys) {
			LauncherItemKey key = LauncherItemKey.unflattenFromString(
					context, stored);
			if (key == null) {
				continue;
			}
			AppIcon icon = allApps.get(key);
			if (icon == null || isFolder(icon) || icon.bitmap == null) {
				continue;
			}
			preview.add(icon.bitmap);
		}
		FolderIcon.Cylinder cylinder = FolderIcon.create(preview);
		AppIcon folderIcon = new AppIcon(
				folderComponentName(folder.id),
				folder.name,
				cylinder.snapshot(),
				null);
		folderIcon.cylinder = cylinder;
		return folderIcon;
	}

	private static void replaceFolderInMenu(MenuItems menu, AppIcon updated) {
		ComponentName name = updated.componentName;
		for (int i = 0, size = menu.size(); i < size; ++i) {
			AppIcon icon = menu.get(i);
			if (name.equals(icon.componentName)) {
				menu.set(i, updated);
			}
		}
	}

	private static boolean removeStaleFolders(
			MenuItems menu,
			Set<ComponentName> live) {
		Set<LauncherItemKey> stale = new HashSet<>();
		for (AppIcon icon : menu) {
			if (isFolder(icon) && !live.contains(icon.componentName)) {
				stale.add(new LauncherItemKey(
						icon.componentName, icon.userHandle));
			}
		}
		if (stale.isEmpty()) {
			return false;
		}
		menu.removeKeys(stale);
		return true;
	}

	private static boolean isPackageMatch(
			AppIcon appIcon,
			String packageName,
			boolean includeShortcuts) {
		return packageName.equals(appIcon.componentName.getPackageName()) ||
				(includeShortcuts && packageName.equals(appIcon.shortcutPackage));
	}
}
