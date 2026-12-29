package com.gomusicdl.android.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * Clearing the last item can synchronously change ExoPlayer to ENDED/IDLE before its loader
 * reports that it stopped. ForwardingSimpleBasePlayer validates the snapshot inside getState(),
 * so normalize the input at the session boundary, before that snapshot is constructed.
 */
@OptIn(UnstableApi::class)
internal class SessionStatePlayer(player: Player) : ForwardingPlayer(player) {
    override fun isLoading(): Boolean = when (playbackState) {
        Player.STATE_IDLE, Player.STATE_ENDED -> false
        else -> super.isLoading()
    }
}
