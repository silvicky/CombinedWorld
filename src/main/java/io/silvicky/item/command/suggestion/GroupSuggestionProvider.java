package io.silvicky.item.command.suggestion;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public class GroupSuggestionProvider implements ServerOnlyCustomSuggestion
{
    public static SuggestionProvider<CommandSourceStack> provider()
    {
        return SuggestionProviders.serverOnly(new GroupSuggestionProvider());
    }

    @Override
    public CompletableFuture<Suggestions> generate(MinecraftServer server, CommandContext<? extends SuggestionContext> commandContext, SuggestionsBuilder suggestionsBuilder)
    {
        Set<String> groups = new HashSet<>();
        for (ServerLevel world : server.getAllLevels())
        {
            groups.add(world.dimension().identifier().getNamespace());
        }
        for (String s : groups) suggestionsBuilder.suggest(s);
        return suggestionsBuilder.buildFuture();
    }
}
