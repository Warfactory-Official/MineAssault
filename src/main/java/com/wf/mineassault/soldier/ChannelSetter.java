package com.wf.mineassault.soldier;

import io.netty.channel.Channel;

/** Implemented by {@code Connection} through {@code mixin.soldier.ConnectionMixin}. */
public interface ChannelSetter {
    void mineassault$setChannel(Channel channel);
}
