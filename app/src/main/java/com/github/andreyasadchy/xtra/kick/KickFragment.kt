package com.github.andreyasadchy.xtra.kick

import android.content.Intent
import android.os.Bundle
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.kick.KickPlayerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.util.Locale

class KickFragment : Fragment(R.layout.fragment_kick) {
    private var loading = false
    private var failed = false
    private var nextPage = 1
    private var hasNext = true
    private lateinit var adapter: KickAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // The adapter belongs to this view; restart paging if the view is recreated.
        loading = false
        failed = false
        nextPage = 1
        hasNext = true
        val list = view.findViewById<RecyclerView>(R.id.kickStreams)
        adapter = KickAdapter { slug ->
            startActivity(Intent(requireContext(), KickPlayerActivity::class.java).putExtra("slug", slug))
        }
        list.layoutManager = GridLayoutManager(requireContext(), 2)
        list.adapter = adapter
        val more = view.findViewById<Button>(R.id.kickMore)
        more.setOnClickListener { loadPage(view, list) }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val manager = recyclerView.layoutManager as GridLayoutManager
                if (dy >= 0 && manager.findLastVisibleItemPosition() >= adapter.itemCount - 4) {
                    loadPage(view, list)
                }
            }
        })
        view.findViewById<Button>(R.id.kickRetry).setOnClickListener {
            failed = false
            loadPage(view, list)
        }
        view.findViewById<Button>(R.id.kickOpenChannel).setOnClickListener { openChannel(view) }
        loadPage(view, list)
    }

    private fun openChannel(view: View) {
        val input = view.findViewById<EditText>(R.id.kickChannelInput).text.toString()
        var value = input.trim().replace(Regex("\\s+"), "").lowercase(Locale.ROOT)
        if (value.contains("://") || value.startsWith("kick.com/") || value.startsWith("www.kick.com/")) {
            val uri = Uri.parse(if (value.contains("://")) value else "https://$value")
            if (uri.host !in listOf("kick.com", "www.kick.com")) value = ""
            else value = uri.pathSegments.firstOrNull().orEmpty()
        }
        val slug = value.removePrefix("@")
        if (!slug.matches(Regex("[a-z0-9_-]{3,}"))) {
            Toast.makeText(requireContext(), R.string.kick_channel_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        val button = view.findViewById<Button>(R.id.kickOpenChannel)
        button.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val repository = (requireActivity().application as XtraApp).xtraModule.kickRepository
                val stream = withContext(Dispatchers.IO) { repository.getChannelStream(slug) }
                if (stream == null || !stream.isLive) {
                    Toast.makeText(requireContext(), R.string.kick_channel_offline, Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(requireContext(), KickPlayerActivity::class.java).putExtra("slug", slug))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                val message = if (e.code() == 404) R.string.kick_channel_not_found else R.string.kick_player_load_error
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(requireContext(), R.string.kick_player_load_error, Toast.LENGTH_SHORT).show()
            } finally {
                button.isEnabled = true
            }
        }
    }

    private fun loadPage(view: View, list: RecyclerView) {
        if (loading || failed || !hasNext) return
        loading = true
        val progress = view.findViewById<ProgressBar>(R.id.kickLoading)
        val message = view.findViewById<TextView>(R.id.kickMessage)
        val retry = view.findViewById<Button>(R.id.kickRetry)
        view.findViewById<Button>(R.id.kickMore).isVisible = false
        progress.isVisible = true
        message.isVisible = false
        retry.isVisible = false
        val owner = viewLifecycleOwner
        owner.lifecycleScope.launch {
            try {
                val repository = (requireActivity().application as XtraApp).xtraModule.kickRepository
                val page = withContext(Dispatchers.IO) { repository.getStreams(nextPage) }
                val rows = page.streams.map { stream ->
                    KickRow(
                        id = stream.id.toString(),
                        slug = stream.channelSlug,
                        channel = stream.channelName,
                        title = stream.title,
                        thumbnail = stream.thumbnailUrl,
                        category = stream.category,
                        viewers = stream.viewerCount.toString(),
                        live = stream.isLive,
                    )
                }
                val added = adapter.append(rows)
                nextPage = page.currentPage + 1
                // Stop if a server repeats a page or returns an empty page despite hasNext.
                hasNext = page.hasNext && added > 0
                if (adapter.itemCount == 0) {
                    message.text = getString(R.string.kick_empty)
                    message.isVisible = true
                }
                loading = false
                progress.isVisible = false
                view.findViewById<Button>(R.id.kickMore).isVisible = hasNext
                // Fill a short viewport even when the user cannot scroll yet.
                if (hasNext) list.post {
                    if (owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.CREATED) &&
                        !list.canScrollVertically(1)
                    ) loadPage(view, list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading = false
                failed = true
                progress.isVisible = false
                message.text = getString(R.string.kick_load_error)
                message.isVisible = true
                retry.isVisible = true
            }
        }
    }
}

private data class KickRow(
    val id: String,
    val slug: String,
    val channel: String,
    val title: String,
    val thumbnail: String?,
    val category: String?,
    val viewers: String,
    val live: Boolean,
)

private class KickAdapter(private val onClick: (String) -> Unit) : RecyclerView.Adapter<KickAdapter.Holder>() {
    private val items = mutableListOf<KickRow>()
    private val ids = mutableSetOf<String>()

    fun append(rows: List<KickRow>): Int {
        val newRows = rows.filter { ids.add(it.id) }
        val start = items.size
        items.addAll(newRows)
        if (newRows.isNotEmpty()) notifyItemRangeInserted(start, newRows.size)
        return newRows.size
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.kick_stream_item, parent, false)
    )

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.channel.text = item.channel
        holder.details.text = listOfNotNull(
            item.category?.takeIf { it.isNotBlank() },
            if (item.live) holder.itemView.context.getString(R.string.kick_viewers, item.viewers) else holder.itemView.context.getString(R.string.kick_offline)
        ).joinToString(" · ")
        Glide.with(holder.thumbnail).load(item.thumbnail).centerCrop().into(holder.thumbnail)
        holder.itemView.setOnClickListener { onClick(item.slug) }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.kickThumbnail)
        val title: TextView = view.findViewById(R.id.kickTitle)
        val channel: TextView = view.findViewById(R.id.kickChannel)
        val details: TextView = view.findViewById(R.id.kickDetails)
    }
}
