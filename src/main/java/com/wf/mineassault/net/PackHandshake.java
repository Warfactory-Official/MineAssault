package com.wf.mineassault.net;

import com.wf.mineassault.MineAssault;
import com.wf.mineassault.pack.ContentPack;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Configuration task: server sends its {@code (packId, sha256)} list, client answers with its own, server compares.
 * Runs after NeoForge registry sync => a missing pack whose items the server has disconnects there first.
 */
public final class PackHandshake {
    public static final ConfigurationTask.Type TASK = new ConfigurationTask.Type(MineAssault.id("pack_check"));

    private PackHandshake() {
    }

    /** {@code builtin}: pack in the sender's mod jar. */
    public record Entry(String id, String sha256, boolean builtin) {
        static final StreamCodec<ByteBuf, Entry> CODEC = StreamCodec.composite(ByteBufCodecs.STRING_UTF8, Entry::id,
                ByteBufCodecs.STRING_UTF8, Entry::sha256, ByteBufCodecs.BOOL, Entry::builtin, Entry::new);

        public static Entry of(ContentPack p) {
            return new Entry(p.id(), p.sha256(), p.builtin());
        }
    }

    public record ServerPacks(List<Entry> packs) implements CustomPacketPayload {
        public static final Type<ServerPacks> TYPE = new Type<>(MineAssault.id("server_packs"));
        static final StreamCodec<ByteBuf, ServerPacks> CODEC = Entry.CODEC.apply(ByteBufCodecs.list())
                .map(ServerPacks::new, ServerPacks::packs);

        @Override
        public Type<ServerPacks> type() {
            return TYPE;
        }
    }

    public record ClientPacks(List<Entry> packs) implements CustomPacketPayload {
        public static final Type<ClientPacks> TYPE = new Type<>(MineAssault.id("client_packs"));
        static final StreamCodec<ByteBuf, ClientPacks> CODEC = Entry.CODEC.apply(ByteBufCodecs.list())
                .map(ClientPacks::new, ClientPacks::packs);

        @Override
        public Type<ClientPacks> type() {
            return TYPE;
        }
    }

    record Task(List<Entry> packs) implements ICustomConfigurationTask {
        @Override
        public void run(Consumer<CustomPacketPayload> sender) {
            sender.accept(new ServerPacks(packs));
        }

        @Override
        public Type type() {
            return TASK;
        }
    }

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("2")
                .configurationToClient(ServerPacks.TYPE, ServerPacks.CODEC,
                        (p, ctx) -> ctx.reply(new ClientPacks(local())))
                .configurationToServer(ClientPacks.TYPE, ClientPacks.CODEC, PackHandshake::onClientPacks);
    }

    public static void onRegisterTasks(RegisterConfigurationTasksEvent event) {
        event.register(new Task(local()));
    }

    private static void onClientPacks(ClientPacks p, IPayloadContext ctx) {
        String problem = mismatch(local(), p.packs());
        if (problem != null) {
            ctx.disconnect(Component.literal(problem));
        } else {
            ctx.finishCurrentTask(TASK);
        }
    }

    private static List<Entry> local() {
        return MineAssault.content().packs().stream().map(Entry::of).toList();
    }

    /** Null => identical sets. */
    @Nullable
    public static String mismatch(List<Entry> server, List<Entry> client) {
        // Duplicate client id => "" => reported as different, never a merge exception.
        Map<String, String> c = client.stream().collect(Collectors.toMap(Entry::id, Entry::sha256, (a, b) -> ""));
        Map<String, String> s = server.stream().collect(Collectors.toMap(Entry::id, Entry::sha256));
        List<String> missing = new ArrayList<>(), differ = new ArrayList<>(), extra = new ArrayList<>();
        for (Entry e : server) {
            String h = c.get(e.id());
            if (h == null) {
                missing.add(e.id());
            } else if (!h.equals(e.sha256())) {
                differ.add(e.id());
            }
        }
        c.keySet().stream().filter(id -> !s.containsKey(id)).sorted().forEach(extra::add);
        if (missing.isEmpty() && differ.isEmpty() && extra.isEmpty()) {
            return null;
        }
        Set<String> builtin = new TreeSet<>();
        Stream.concat(server.stream(), client.stream()).filter(Entry::builtin).map(Entry::id).forEach(builtin::add);
        List<String> all = Stream.of(missing, differ, extra).flatMap(List::stream).toList();
        StringBuilder b = new StringBuilder("MineAssault content packs differ from the server.");
        Map<String, List<String>> parts = new LinkedHashMap<>();
        parts.put("Missing", missing);
        parts.put("Different contents", differ);
        parts.put("Not on the server", extra);
        parts.forEach((k, v) -> {
            if (!v.isEmpty()) {
                b.append('\n').append(k).append(": ").append(String.join(", ", v));
            }
        });
        List<String> jar = all.stream().filter(builtin::contains).toList();
        if (!jar.isEmpty()) {
            b.append("\nBuilt-in (MineAssault jar): ").append(String.join(", ", jar))
                    .append(". Use the server's MineAssault version.");
        }
        if (jar.size() < all.size()) {
            b.append("\nInstall exactly the server's packs into <game dir>/mineassault/packs.");
        }
        return b.toString();
    }
}
