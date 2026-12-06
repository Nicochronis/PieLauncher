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
import de.markusfisch.android.pielauncher.content.Folder;

public class FoldersAdapter extends ArrayAdapter<FoldersAdapter.Row> {
	public static class Row {
		public final Folder folder;
		public final Bitmap icon;

		public Row(Folder folder, Bitmap icon) {
			this.folder = folder;
			this.icon = icon;
		}
	}

	public FoldersAdapter(Context context, List<Row> rows) {
		super(context, 0, rows);
	}

	@Override
	public View getView(int position, View convertView, ViewGroup parent) {
		if (convertView == null) {
			convertView = LayoutInflater.from(parent.getContext())
					.inflate(R.layout.item_folder, parent, false);
		}
		ViewHolder holder = getViewHolder(convertView);
		Row row = getItem(position);
		if (row != null) {
			holder.nameView.setText(row.folder.name);
			holder.iconView.setImageBitmap(row.icon);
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
