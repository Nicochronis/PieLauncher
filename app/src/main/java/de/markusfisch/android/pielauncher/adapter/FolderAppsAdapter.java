package de.markusfisch.android.pielauncher.adapter;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

import de.markusfisch.android.pielauncher.R;

public class FolderAppsAdapter extends ArrayAdapter<FolderAppsAdapter.Row> {
	public static class Row {
		public final String key;
		public final String label;
		public final Bitmap icon;

		public Row(String key, String label, Bitmap icon) {
			this.key = key;
			this.label = label;
			this.icon = icon;
		}
	}

	public FolderAppsAdapter(Context context, List<Row> rows) {
		super(context, 0, rows);
	}

	@Override
	public View getView(int position, View convertView, ViewGroup parent) {
		if (convertView == null) {
			convertView = LayoutInflater.from(parent.getContext())
					.inflate(R.layout.item_folder_app, parent, false);
		}
		ViewHolder holder = getViewHolder(convertView);
		Row row = getItem(position);
		if (row != null) {
			holder.nameView.setText(row.label);
			holder.iconView.setImageBitmap(row.icon);
			holder.iconView.setContentDescription(row.label);
		}
		return convertView;
	}

	private static ViewHolder getViewHolder(View view) {
		ViewHolder holder = (ViewHolder) view.getTag();
		if (holder == null) {
			holder = new ViewHolder();
			holder.iconView = view.findViewById(R.id.icon);
			holder.nameView = view.findViewById(R.id.name);
			view.setTag(holder);
		}
		return holder;
	}

	private static final class ViewHolder {
		private ImageView iconView;
		private TextView nameView;
	}
}
