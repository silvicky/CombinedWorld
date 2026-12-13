package io.silvicky.item.command.suggestion;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.silvicky.item.backrooms.VecTransformer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.server.MinecraftServer;

import java.util.concurrent.CompletableFuture;

public class TransformerSuggestionProvider implements ServerOnlyCustomSuggestion
{
    public static SuggestionProvider<CommandSourceStack> provider()
    {
        return SuggestionProviders.serverOnly(new TransformerSuggestionProvider());
    }

    @Override
    public CompletableFuture<Suggestions> generate(MinecraftServer server, CommandContext<? extends SuggestionContext> commandContext, SuggestionsBuilder suggestionsBuilder)
    {
        for (String s : VecTransformer.registry.keySet()) suggestionsBuilder.suggest(s);
        return suggestionsBuilder.buildFuture();
    }
}
