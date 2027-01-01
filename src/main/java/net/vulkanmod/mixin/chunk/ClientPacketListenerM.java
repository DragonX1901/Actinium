package net.vulkanmod.mixin.chunk;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.ChunkPos;
import net.vulkanmod.render.chunk.WorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public class ClientPacketListenerM {
   @Shadow
   private ClientLevel level;

   @Inject(method = "applyLightData", at = @At("RETURN"))
   private void setChunkStatus(int x, int z, ClientboundLightUpdatePacketData clientboundLightUpdatePacketData, CallbackInfo ci) {
      WorldRenderer renderer = WorldRenderer.forLevel(this.level);
      if (renderer != null) {
         renderer.getChunkStatusMap().setChunkStatus(x, z, (byte)2);
      }
   }

   @Inject(method = "handleForgetLevelChunk", at = @At("RETURN"))
   private void resetChunkStatus(ClientboundForgetLevelChunkPacket clientboundForgetLevelChunkPacket, CallbackInfo ci) {
      ChunkPos chunkPos = clientboundForgetLevelChunkPacket.pos();
      // A mod with its own chunk cache may not go through ClientChunkCache.drop, so both flags go here.
      WorldRenderer renderer = WorldRenderer.forLevel(this.level);
      if (renderer != null) {
         renderer.getChunkStatusMap().resetChunkStatus(chunkPos.x, chunkPos.z, (byte)3);
      }
   }
}
