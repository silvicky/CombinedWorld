package io.silvicky.item.worldgen;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.*;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

public class DecayWorldGen extends ChunkGenerator
{
    public static final MapCodec<DecayWorldGen> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    ChunkGenerator.CODEC.fieldOf("base").forGetter(generator -> generator.baseGen),
                    Codec.STRING.xmap(WorldGens.decayRuleMap::get, DecayRule::name).fieldOf("settings").forGetter(generator -> generator.rule)
            ).apply(instance, instance.stable(DecayWorldGen::new)));

    private final ChunkGenerator baseGen;

    private final DecayRule rule;

    /**
     * The world's noise state, kept so the methods that are not handed one can still ask the rule.
     *
     * <p>Half the methods that take a position - the biome and structure stages, and the mob lookups - are
     * never passed a {@link RandomState}, so there is nothing to hand the rule without keeping one. It is
     * recorded from {@link #noise} and is immutable, so sharing it is safe; {@code getOrCreateRandomFactory}
     * derives its factory from the seed alone, so a rule draws the same values whichever stage asked.
     *
     * <p>Null until {@code noise} has run, which is why {@link #decayed} treats null as "do not decay" - a
     * generator asked before its world exists should generate rather than guess.
     */
    private volatile @Nullable RandomState randomState;

    public DecayWorldGen(ChunkGenerator baseGen, DecayRule rule)
    {
        super(baseGen.getBiomeSource());
        this.baseGen=baseGen;
        this.rule=rule;
    }

    public RandomState noise(HolderGetter<NormalNoise> noises, long levelSeed)
    {
        RandomState made;
        if(baseGen instanceof NoiseBasedChunkGenerator generator)
        {
            made=RandomState.createForTesting(noises, levelSeed, generator.generatorSettings().value());
        }
        else if(baseGen instanceof DecayWorldGen decayWorldGen)
        {
            //Nested decay wraps the same world, so the inner generator's state is the right one to share.
            made=decayWorldGen.randomState;
        }
        else
        {
            //No noise settings to take bounds from, so the generator's own are used. Only the seed matters
            //here - a rule asks this state for a positional random factory, which is derived from the seed
            //alone - but passing the real bounds keeps the surface system consistent with the world it
            //describes instead of guessing at an overworld's.
            made=new RandomState(noises, levelSeed, false, NoiseRouterData.none(),
                    new VerticalAnchor.Context(baseGen.getMinY(), baseGen.getGenDepth(), baseGen.getSeaLevel()));
        }
        this.randomState=made;
        return made;
    }

    @Override
    public void validate()
    {
        baseGen.validate();
    }

    @Override
    protected @NonNull MapCodec<? extends ChunkGenerator> codec()
    {
        return CODEC;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Not decayed, and not the gap it looks like. A {@link ChunkGeneratorStructureState} covers a whole
     * region - 32x32 chunks - rather than one chunk, so a per-chunk rule has no single answer to give it, and
     * it is built once during level setup before any chunk position is in play.
     *
     * <p>Consulting the rule here would also achieve nothing. Structure starts are placed by radius from a
     * seed chunk, and a chunk past the decay boundary is far enough out that no structure reaches it, so the
     * stage that would place them never visits it. Deciding early that a region is "too far" cannot skip work
     * that was not going to happen, and could only skip placing a structure the player is close enough to see.
     */
    @Override
    public @NonNull ChunkGeneratorStructureState createState(@NonNull HolderLookup<StructureSet> structureSets, @NonNull RandomState randomState, long legacyLevelSeed)
    {
        return baseGen.createState(structureSets, randomState, legacyLevelSeed);
    }

    @Override
    public @NonNull Optional<Identifier> getTypeNameForDataFixer()
    {
        return baseGen.getTypeNameForDataFixer();
    }

    /**
     * {@inheritDoc}
     *
     * <p>The biome stage is two calls in this version: this one fills the noise biomes, and
     * {@link #createBiomes} applies the decorated resolver afterwards. Both are gated by the same rule, so a
     * skipped chunk is never left half-filled - a protochunk with noise biomes but no decorated ones is
     * exactly the state the later stages read unconditionally.
     */
    @Override
    public @NonNull CompletableFuture<ChunkAccess> createNoiseBiomes(@NonNull RandomState randomState, @NonNull Blender blender, @NonNull ProtoChunk protoChunk, @NonNull PalettedContainerFactory palettedContainerFactory)
    {
        if(decayed(protoChunk.getPos(),randomState))return CompletableFuture.completedFuture(protoChunk);
        return baseGen.createNoiseBiomes(randomState, blender, protoChunk, palettedContainerFactory);
    }

    @Override
    public @NonNull CompletableFuture<ChunkAccess> createBiomes(@NonNull NoiseBiomeResolver biomeResolver, @NonNull RandomState randomState, @NonNull ChunkAccess protoChunk)
    {
        if(decayed(protoChunk.getPos(),randomState))return CompletableFuture.completedFuture(protoChunk);
        return baseGen.createBiomes(biomeResolver, randomState, protoChunk);
    }

    @Override
    public @Nullable Pair<BlockPos, Holder<Structure>> findNearestMapStructure(@NonNull ServerLevel level, @NonNull HolderSet<Structure> wantedStructures, @NonNull BlockPos pos, int maxSearchRadius, boolean createReference)
    {
        if(decayed(pos,null))return null;
        return baseGen.findNearestMapStructure(level, wantedStructures, pos, maxSearchRadius, createReference);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Not decayed, and this is the one method that would need a new interface rather than a new check. A
     * {@link WorldGenRegion} spans several chunks and keeps its centre chunk in a private field with no
     * accessor in this version, so there is no position to ask about without reaching into it by mixin - and
     * even then, "should this region be decayed" is not a question a per-chunk rule can answer.
     *
     * <p>It is also moot in practice. Mobs are spawned per chunk from the chunk's own population data, so a
     * region this far out is not spawning anything to skip.
     */
    @Override
    public void spawnOriginalMobs(@NonNull WorldGenRegion worldGenRegion)
    {
        baseGen.spawnOriginalMobs(worldGenRegion);
    }

    @Override
    public int getSpawnHeight(@NonNull LevelHeightAccessor heightAccessor)
    {
        return baseGen.getSpawnHeight(heightAccessor);
    }

    @Override
    public @NonNull BiomeSource getBiomeSource()
    {
        return baseGen.getBiomeSource();
    }

    @Override
    public int getGenDepth()
    {
        return baseGen.getGenDepth();
    }

    @Override
    public @NonNull WeightedList<MobSpawnSettings.SpawnerData> getMobsAt(@NonNull Level level, @NonNull StructureManager structureManager, @NonNull MobCategory mobCategory, @NonNull BlockPos pos)
    {
        if(decayed(pos,null))return WeightedList.of();
        return baseGen.getMobsAt(level, structureManager, mobCategory, pos);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Decayed like every other stage. In practice no structure start reaches a chunk this far out - they
     * are placed by radius from a seed chunk, and the decay boundary is well beyond any radius the player can
     * see - so this check rarely has anything to stop. It is here because a stage that skipped generation only
     * for some chunks would leave references dangling in chunks that were generated, and the cost of asking is
     * one map lookup.
     */
    @Override
    public @NonNull CompletableFuture<ChunkAccess> createStructures(HolderGetter.@NonNull Provider registries, @NonNull ChunkGeneratorStructureState state, @NonNull StructureManager structureManager, @NonNull ChunkAccess centerChunk, @NonNull StructureTemplateManager structureTemplateManager, @NonNull ResourceKey<Level> level)
    {
        if(decayed(centerChunk.getPos(),null))return CompletableFuture.completedFuture(centerChunk);
        return baseGen.createStructures(registries, state, structureManager, centerChunk, structureTemplateManager, level);
    }

    @Override
    public void createReferences(@NonNull WorldGenLevel level, @NonNull StructureManager structureManager, @NonNull ChunkAccess centerChunk)
    {
        if(decayed(centerChunk.getPos(),null))return;
        baseGen.createReferences(level, structureManager, centerChunk);
    }

    @Override
    public @NonNull CompletableFuture<ChunkAccess> buildTerrain(@NonNull ChunkAccess centerChunk, @NonNull Blender blender, @NonNull RandomState randomState, @NonNull StructureManager structureManager, @NonNull WorldGenRegion carverBiomeRegion, @NonNull Set<Holder<Biome>> possibleBiomes)
    {
        if(decayed(centerChunk.getPos(),randomState))return CompletableFuture.completedFuture(centerChunk);
        return baseGen.buildTerrain(centerChunk,blender,randomState,structureManager,carverBiomeRegion,possibleBiomes);
    }

    @Override
    public int getSeaLevel()
    {
        return baseGen.getSeaLevel();
    }

    @Override
    public int getMinY()
    {
        return baseGen.getMinY();
    }

    @Override
    public @NonNull NoiseColumn getBaseColumn(int x, int z, @NonNull LevelHeightAccessor heightAccessor, @NonNull RandomState randomState)
    {
        if(decayed(x,z,randomState))return emptyColumn(heightAccessor);
        return baseGen.getBaseColumn(x, z, heightAccessor, randomState);
    }

    @Override
    public int getFirstFreeHeight(int x, int z, Heightmap.@NonNull Types type, @NonNull LevelHeightAccessor heightAccessor, @NonNull RandomState randomState)
    {
        if(decayed(x,z,randomState))return emptyHeight(heightAccessor);
        return baseGen.getFirstFreeHeight(x, z, type, heightAccessor, randomState);
    }

    @Override
    public int getFirstOccupiedHeight(int x, int z, Heightmap.@NonNull Types type, @NonNull LevelHeightAccessor heightAccessor, @NonNull RandomState randomState)
    {
        if(decayed(x,z,randomState))return emptyHeight(heightAccessor)-1;
        return baseGen.getFirstOccupiedHeight(x, z, type, heightAccessor, randomState);
    }

    @Override
    /**
     * {@inheritDoc}
     *
     * <p>Not decayed. This one does have a position - a {@link BlockPos} and a {@link RandomState} - so it
     * could be, and deliberately is not: it is the F3 debug dump, and reporting less about a distant chunk
     * would make this generator harder to inspect rather than cheaper. Every other method here that declines to
     * decay does so because there is nothing to ask about; this one declines because the honest answer is
     * always the full one.
     */
    public void addDebugScreenInfo(@NonNull BiConsumer<String, String> result, @NonNull RandomState randomState, @NonNull BlockPos feetPos, @NonNull SamplerContext samplerContext)
    {
        baseGen.addDebugScreenInfo(result,randomState,feetPos,samplerContext);
    }

    @Override
    public @NonNull BiomeGenerationSettings getBiomeGenerationSettings(@NonNull Holder<Biome> biome)
    {
        return baseGen.getBiomeGenerationSettings(biome);
    }

    @Override
    public void applyBiomeDecoration(final @NonNull WorldGenLevel level, final @NonNull ChunkAccess chunk, final @NonNull StructureManager structureManager)
    {
        if(decayed(chunk.getPos(),null))return;
        baseGen.applyBiomeDecoration(level, chunk, structureManager);
    }

    /**
     * Whether the chunk at {@code pos} should be skipped.
     * <p>Prefers the state the caller was handed, falling back to the one recorded at setup. A rule that needs
     * to dit
     *      *her its boundary gets the same factory either way, since {@code getOrCreateRandomFactory} is a pure
     * function of the seed.
     */
    private boolean decayed(ChunkPos pos,@Nullable RandomState state)
    {
        RandomState usable=state!=null?state:randomState;
        if(usable==null)return false;
        return rule.decay(pos,usable);
    }

    /** A block position names a chunk by the two high bits of its horizontal coordinates. */
    private boolean decayed(BlockPos pos,@Nullable RandomState state)
    {
        return decayed(new ChunkPos(pos.getX()>>4,pos.getZ()>>4),state);
    }

    /** The sampling methods are handed a column, not a chunk, so the chunk is derived from it. */
    private boolean decayed(int x,int z,@Nullable RandomState state)
    {
        return decayed(new ChunkPos(x>>4,z>>4),state);
    }

    /**
     * The height of a column that was never generated.
     *
     * <p>The floor of the world, which is the bottom of an empty column. The other two height queries are
     * defined in terms of this one in vanilla - {@code getFirstFreeHeight} is {@code getBaseHeight}, and
     * {@code getFirstOccupiedHeight} is {@code getBaseHeight} minus one - so they are answered here by the
     * same arithmetic rather than by three independently chosen constants, which is what keeps them from
     * drifting apart.
     */
    private int emptyHeight(@NonNull LevelHeightAccessor heightAccessor)
    {
        return heightAccessor.getMinY();
    }

    /** A column of air, which is what an ungenerated chunk looks like to anything that samples it. */
    private @NonNull NoiseColumn emptyColumn(@NonNull LevelHeightAccessor heightAccessor)
    {
        //The constructor fills the column with air, so there is no list of states to build any more.
        return new NoiseColumn(heightAccessor.getMinY(), heightAccessor.getHeight());
    }
}
