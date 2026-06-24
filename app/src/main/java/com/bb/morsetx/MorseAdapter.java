package com.bb.morsetx;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class MorseAdapter extends RecyclerView.Adapter<MorseAdapter.VH> {

    public interface OnItemClick {
        void onClick(String character);
    }

    private final List<String[]> items; // each item: [char, morse]
    private final OnItemClick listener;

    public MorseAdapter(List<String[]> items, OnItemClick listener) {
        this.items = items;
        this.listener = listener;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_morse, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        String[] item = items.get(position);
        holder.tvLetter.setText(item[0]);
        holder.tvCode.setText(item[1]);
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onClick(item[0]);
        });
    }

    @Override
    public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView tvLetter, tvCode;
        VH(@NonNull View v) {
            super(v);
            tvLetter = v.findViewById(R.id.tvLetter);
            tvCode   = v.findViewById(R.id.tvCode);
        }
    }
}
