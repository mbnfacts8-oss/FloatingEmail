package com.floatingemail.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.floatingemail.app.R
import com.floatingemail.app.data.MailSummary

class MessageAdapter(private val onClick: (MailSummary) -> Unit) : RecyclerView.Adapter<MessageAdapter.MsgViewHolder>() {
    private var items: List<MailSummary> = emptyList()
    fun submitList(newItems: List<MailSummary>) { items = newItems; notifyDataSetChanged() }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = MsgViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false))
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: MsgViewHolder, position: Int) {
        val item = items[position]
        val sender = item.fromName.ifBlank { item.fromAddress }
        holder.avatar.text = sender.firstOrNull()?.uppercase() ?: "M"
        holder.sender.text = sender
        holder.time.text = if (item.createdAt.length >= 16) item.createdAt.substring(11, 16) else item.createdAt
        holder.subject.text = item.subject; holder.intro.text = item.intro
        holder.itemView.setOnClickListener { onClick(item) }
    }
    class MsgViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val avatar: TextView = view.findViewById(R.id.tv_msg_avatar)
        val sender: TextView = view.findViewById(R.id.tv_msg_sender)
        val time: TextView = view.findViewById(R.id.tv_msg_time)
        val subject: TextView = view.findViewById(R.id.tv_msg_subject)
        val intro: TextView = view.findViewById(R.id.tv_msg_intro)
    }
}
