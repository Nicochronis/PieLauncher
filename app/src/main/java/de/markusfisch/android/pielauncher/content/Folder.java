package de.markusfisch.android.pielauncher.content;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// A named set of launcher items. itemKeys use the same flattened form as
// pie menu entries so a folder survives the same way an app on the pie does.
public final class Folder {
	public final long id;
	public final String name;
	public final List<String> itemKeys;

	public Folder(long id, String name, List<String> itemKeys) {
		this.id = id;
		this.name = name == null ? "" : name;
		List<String> keys = new ArrayList<>();
		if (itemKeys != null) {
			for (String key : itemKeys) {
				if (key != null && key.length() > 0) {
					keys.add(key);
				}
			}
		}
		this.itemKeys = Collections.unmodifiableList(keys);
	}

	public static String normalizeName(String name, String fallback) {
		if (name == null) {
			return fallback;
		}
		String trimmed = name.trim();
		if (trimmed.length() == 0) {
			return fallback;
		}
		return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
	}

	// Keeps keys that are not on screen (uninstalled or currently locked)
	// and drops visible keys the user unchecked. Newly checked keys are
	// appended in list order.
	public static List<String> mergeKeys(
			List<String> previous,
			List<String> displayed,
			List<String> checkedInOrder) {
		Set<String> shown = new HashSet<>();
		if (displayed != null) {
			for (String key : displayed) {
				if (key != null) {
					shown.add(key);
				}
			}
		}
		Set<String> checked = new HashSet<>();
		if (checkedInOrder != null) {
			for (String key : checkedInOrder) {
				if (key != null) {
					checked.add(key);
				}
			}
		}
		List<String> merged = new ArrayList<>();
		Set<String> have = new HashSet<>();
		if (previous != null) {
			for (String key : previous) {
				if (key == null || !have.add(key)) {
					continue;
				}
				if (!shown.contains(key) || checked.contains(key)) {
					merged.add(key);
				}
			}
		}
		if (checkedInOrder != null) {
			for (String key : checkedInOrder) {
				if (key != null && have.add(key)) {
					merged.add(key);
				}
			}
		}
		return merged;
	}
}
