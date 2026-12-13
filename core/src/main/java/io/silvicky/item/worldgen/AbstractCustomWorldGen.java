package io.silvicky.item.worldgen;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.jspecify.annotations.NonNull;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

public abstract class AbstractCustomWorldGen extends ChunkGenerator
{
    public AbstractCustomWorldGen(BiomeSource biomeSource)
    {
        super(biomeSource);
    }

    @Override
    protected abstract @NonNull MapCodec<? extends ChunkGenerator> codec();

    protected abstract CompletableFuture<ChunkAccess> gen(@NonNull ChunkAccess chunk, @NonNull RandomState randomState);

    @Override
    public void spawnOriginalMobs(@NonNull WorldGenRegion worldGenRegion)
    {

    }

    @Override
    public int getGenDepth()
    {
        return 64;
    }

    @Override
    public @NonNull CompletableFuture<ChunkAccess> buildTerrain(@NonNull ChunkAccess centerChunk, @NonNull Blender blender, @NonNull RandomState randomState, @NonNull StructureManager structureManager, @NonNull WorldGenRegion carverBiomeRegion, @NonNull Set<Holder<Biome>> possibleBiomes)
    {
        return gen(centerChunk, randomState);
    }

    @Override
    public int getSeaLevel()
    {
        return 0;
    }

    @Override
    public int getMinY()
    {
        return 0;
    }

    /**
     * Everything a column query sees is air, so the first free position in one is the top of the world.
     *
     * <p>{@code getBaseHeight} is gone in this version; {@link #getFirstFreeHeight} is the query that took
     * its place, and vanilla derives {@code getFirstOccupiedHeight} from it, so answering here covers all
     * three.
     */
    @Override
    public int getFirstFreeHeight(int x, int z, Heightmap.@NonNull Types type, @NonNull LevelHeightAccessor heightAccessor, @NonNull RandomState randomState)
    {
        return heightAccessor.getHeight();
    }

    @Override
    public @NonNull NoiseColumn getBaseColumn(int x, int z, @NonNull LevelHeightAccessor heightAccessor, @NonNull RandomState randomState)
    {
        //The constructor fills the column with air; there is no list of states to build any more.
        return new NoiseColumn(heightAccessor.getMinY(), heightAccessor.getHeight());
    }

    @Override
    public void addDebugScreenInfo(@NonNull BiConsumer<String, String> result, @NonNull RandomState randomState, @NonNull BlockPos feetPos, @NonNull SamplerContext samplerContext)
    {

    }

    @Override
    public void applyBiomeDecoration(final @NonNull WorldGenLevel level, final @NonNull ChunkAccess chunk, final @NonNull StructureManager structureManager)
    {

    }
}
