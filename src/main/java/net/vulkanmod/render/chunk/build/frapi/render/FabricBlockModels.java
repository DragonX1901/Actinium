package net.vulkanmod.render.chunk.build.frapi.render;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.mesh.MeshBuilder;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadView;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.vulkanmod.render.chunk.build.frapi.VulkanModRenderer;
import net.vulkanmod.render.chunk.build.frapi.api.material.BlendMode;
import net.vulkanmod.render.chunk.build.frapi.api.material.RenderMaterial;
import net.vulkanmod.render.chunk.build.frapi.api.material.ShadeMode;
import net.vulkanmod.render.chunk.build.frapi.api.util.TriState;
import net.vulkanmod.render.chunk.build.frapi.mesh.MutableQuadViewImpl;
import org.jetbrains.annotations.Nullable;

public final class FabricBlockModels implements RenderContext {
   private final AbstractBlockRenderContext target;
   private final Map<net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial, RenderMaterial> materials = new IdentityHashMap<>();
   private final ObjectArrayList<QuadTransform> transforms = new ObjectArrayList<>();
   private final ObjectArrayList<ModelData> modelData = new ObjectArrayList<>();
   private final BakedModelConsumer modelConsumer = new BakedModelConsumer() {
      @Override
      public void accept(BakedModel model) {
         this.accept(model, FabricBlockModels.this.target.blockState);
      }

      @Override
      public void accept(BakedModel model, @Nullable BlockState state) {
         FabricBlockModels.this.emitQuads(model, state);
      }
   };
   private Supplier<RandomSource> random;
   private RenderType layer;
   private MeshBuilder collected;
   private QuadEmitter scratch;
   private boolean emitting;

   public FabricBlockModels(AbstractBlockRenderContext target) {
      this.target = target;
   }

   public boolean emit(BakedModel model, BlockState state, Supplier<RandomSource> random, ModelData modelData, RenderType layer) {
      if (((FabricBakedModel)model).isVanillaAdapter() || !this.prepare()) {
         return false;
      }

      this.random = random;
      this.layer = layer;
      this.modelData.push(modelData);
      boolean ambientOcclusion = this.target.defaultAO;
      this.target.defaultAO &= model.useAmbientOcclusion();

      try {
         this.emitQuads(model, state);
         this.flush();
      } finally {
         this.target.defaultAO = ambientOcclusion;
         this.transforms.clear();
         this.modelData.clear();
         this.discard();
      }

      return true;
   }

   public BakedModel withoutFabricHooks(BakedModel model) {
      return ((FabricBakedModel)model).isVanillaAdapter() ? model : new PlainModel(model);
   }

   private boolean prepare() {
      if (this.collected == null) {
         Renderer renderer = RendererAccess.INSTANCE.getRenderer();
         if (renderer == null) {
            return false;
         }

         this.collected = renderer.meshBuilder();
         this.scratch = renderer.meshBuilder().getEmitter();
      }

      return true;
   }

   private void emitQuads(BakedModel model, BlockState state) {
      ((FabricBakedModel)model).emitBlockQuads(this.target.renderRegion, state, this.target.blockPos, this.random, this);
   }

   private void flush() {
      if (this.emitting) {
         this.collected.build().forEach(this::render);
      }
   }

   private void discard() {
      if (this.emitting) {
         this.collected.build();
         this.emitting = false;
      }
   }

   private void render(QuadView quad) {
      if (!this.transforms.isEmpty()) {
         this.scratch.copyFrom(quad);
         for (int i = this.transforms.size() - 1; i >= 0; i--) {
            if (!this.transforms.get(i).transform(this.scratch)) {
               return;
            }
         }

         quad = this.scratch;
      }

      MutableQuadViewImpl own = (MutableQuadViewImpl)this.target.getEmitter();
      for (int i = 0; i < 4; i++) {
         own.pos(i, quad.x(i), quad.y(i), quad.z(i));
         own.color(i, quad.color(i));
         own.uv(i, quad.u(i), quad.v(i));
         own.lightmap(i, quad.lightmap(i));
         if (quad.hasNormal(i)) {
            own.normal(i, quad.normalX(i), quad.normalY(i), quad.normalZ(i));
         }
      }

      own.cullFace(quad.cullFace());
      own.nominalFace(quad.nominalFace());
      own.colorIndex(quad.colorIndex());
      own.tag(quad.tag());
      own.material(this.materials.computeIfAbsent(quad.material(), FabricBlockModels::convert));
      own.emitDirectly();
   }

   private static RenderMaterial convert(net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial material) {
      return VulkanModRenderer.INSTANCE.materialFinder()
         .blendMode(BlendMode.values()[material.blendMode().ordinal()])
         .disableColorIndex(material.disableColorIndex())
         .emissive(material.emissive())
         .disableDiffuse(material.disableDiffuse())
         .ambientOcclusion(TriState.values()[material.ambientOcclusion().ordinal()])
         .shadeMode(ShadeMode.values()[material.shadeMode().ordinal()])
         .find();
   }

   @Override
   public QuadEmitter getEmitter() {
      this.emitting = true;
      return this.collected.getEmitter();
   }

   @Override
   public boolean hasTransform() {
      return !this.transforms.isEmpty();
   }

   @Override
   public void pushTransform(QuadTransform transform) {
      this.flush();
      this.transforms.push(transform);
   }

   @Override
   public void popTransform() {
      this.flush();
      this.transforms.pop();
   }

   @Override
   public boolean isFaceCulled(@Nullable Direction face) {
      return this.target.isFaceCulled(face);
   }

   @Override
   public ItemDisplayContext itemTransformationMode() {
      throw new IllegalStateException("itemTransformationMode() can only be called on an item render context.");
   }

   @Override
   public BakedModelConsumer bakedModelConsumer() {
      return this.modelConsumer;
   }

   @Override
   public ModelData getModelData() {
      return this.modelData.top();
   }

   @Override
   public void pushModelData(ModelData data) {
      this.modelData.push(data);
   }

   @Override
   public void popModelData() {
      this.modelData.pop();
   }

   @Override
   public RenderType getRenderType() {
      return this.layer;
   }

   private static final class PlainModel extends BakedModelWrapper<BakedModel> implements FabricBakedModel {
      PlainModel(BakedModel model) {
         super(model);
      }

      @Override
      public boolean isVanillaAdapter() {
         return true;
      }
   }
}
