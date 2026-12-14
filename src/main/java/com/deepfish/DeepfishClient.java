package com.deepfish;

import com.google.gson.Gson;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.client.render.model.BakedModel;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.InputStream;

public class DeepfishClient implements ClientModInitializer {
    public static final Identifier TEX = new Identifier("deepfish", "textures/model.png");
    public static final Identifier QUADS = new Identifier("deepfish", "quads.json");
    private static QuadData data;
    private static boolean triedLoad = false;
    private static Vec3d lastPos = null;
    private static float walkPhase = 0f;
    private static float walkAmount = 0f;
    private static float lookYaw = 0f;
    private static boolean lookInit = false;

    private static float wrapDeg(float a) {
        a %= 360f;
        if (a > 180f) a -= 360f;
        if (a < -180f) a += 360f;
        return a;
    }

    private static boolean hostileNear(MinecraftClient mc, Vec3d pos, double range) {
        String[] names = {"zombie", "skeleton", "spider", "creeper", "enderman", "witch",
                "pillager", "vindicator", "ravager", "slime", "phantom", "drowned", "husk",
                "stray", "blaze", "ghast", "magma_cube", "zoglin", "hoglin", "piglin_brute"};
        for (var e : mc.world.getEntities()) {
            if (e == null) continue;
            String key = e.getType().getTranslationKey().toLowerCase();
            boolean hit = false;
            for (String n : names) if (key.endsWith(n)) { hit = true; break; }
            if (!hit) continue;
            if (e.getPos().squaredDistanceTo(pos) <= range * range) return true;
        }
        return false;
    }

    @Override
    public void onInitializeClient() {
        WorldRenderEvents.AFTER_ENTITIES.register(DeepfishClient::render);
    }

    private static void ensureLoaded(MinecraftClient mc) {
        if (data != null || triedLoad) return;
        triedLoad = true;
        try {
            try (InputStream in = mc.getResourceManager().getResource(QUADS).orElseThrow().getInputStream()) {
                data = new Gson().fromJson(new String(in.readAllBytes()), QuadData.class);
            }
            try (InputStream in = mc.getResourceManager().getResource(TEX).orElseThrow().getInputStream()) {
                NativeImage img = NativeImage.read(in);
                mc.getTextureManager().registerTexture(TEX, new NativeImageBackedTexture(img));
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void render(WorldRenderContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ensureLoaded(mc);
        if (data == null || mc.world == null) return;
        for (PlayerEntity p : mc.world.getPlayers()) {
            if (!p.getName().getString().equals("deepdeep")) continue;
            Vec3d pos = p.getLerpedPos(ctx.tickDelta());
            float yaw = p.prevBodyYaw + (p.bodyYaw - p.prevBodyYaw) * ctx.tickDelta();
            float horiz = 0f;
            if (lastPos != null) {
                double dx = pos.x - lastPos.x;
                double dz = pos.z - lastPos.z;
                horiz = (float) Math.sqrt(dx * dx + dz * dz);
            }
            lastPos = pos;
            float target = Math.min(1f, horiz * 40f);
            walkAmount += (target - walkAmount) * 0.35f;
            if (walkAmount < 0.02f) walkAmount = 0f;
            walkPhase += horiz * 140f;
            float swing = (float) Math.sin(walkPhase) * 40f * walkAmount;
            float bob = (float) Math.abs(Math.sin(walkPhase)) * 1.2f * walkAmount;

            // idle look-at: if the local player is within 5 blocks and we are safe,
            // turn the model's body to face the player.
            boolean safe = !hostileNear(mc, pos, 8.0);
            if (safe) {
                for (var eff : p.getStatusEffects()) {
                    if (!eff.getEffectType().isBeneficial()) { safe = false; break; }
                }
            }
            if (safe && walkAmount < 0.05f && mc.player != null && mc.player != p) {
                double dx = mc.player.getX() - pos.x;
                double dz = mc.player.getZ() - pos.z;
                if (dx * dx + dz * dz <= 25.0) {
                    float want = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
                    float cur = lookInit ? lookYaw : yaw;
                    lookYaw = cur + wrapDeg(want - cur) * 0.25f;
                    lookInit = true;
                    yaw = lookYaw;
                } else {
                    lookInit = false;
                }
            } else {
                lookInit = false;
            }
            MatrixStack ms = ctx.matrixStack();
            Vec3d cam = ctx.camera().getPos();
            ms.push();
            ms.translate(pos.x - cam.x, pos.y - cam.y, pos.z - cam.z);
            ms.translate(0f, -2.855f / 16f, 0f);
            ms.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(180f - yaw));
            ms.scale(1f / 16f, 1f / 16f, 1f / 16f);
            Matrix4f mat = ms.peek().getPositionMatrix();
            Matrix3f nm = new Matrix3f(ms.peek().getNormalMatrix());
            VertexConsumerProvider consumers = ctx.consumers();
            VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutoutNoCull(TEX));
            for (QuadData.Quad q : data.quads) {
                Matrix4f partM = partMatrix(q.part, swing, bob);
                Matrix4f qm = new Matrix4f(mat).mul(partM);
                Matrix3f qnm = new Matrix3f(qm);
                Vector3f n = new Vector3f(q.n[0], q.n[1], q.n[2]).mul(qnm).normalize();
                for (int i = 0; i < 4; i++) {
                    Vector3f vp = new Vector3f(q.p[i][0], q.p[i][1], q.p[i][2]);
                    qm.transformPosition(vp);
                    vc.vertex(vp.x(), vp.y(), vp.z(), 1f, 1f, 1f, 1f,
                            q.uv[i][0], q.uv[i][1], OverlayTexture.DEFAULT_UV, 0xF000F0,
                            n.x(), n.y(), n.z());
                }
            }
            ItemRenderer ir = mc.getItemRenderer();
            ItemStack held = p.getMainHandStack();
            if (!held.isEmpty()) {
                ms.push();
                ms.translate(5.2f, 14.5f, -1.5f);
                ms.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-35f - p.handSwingProgress * 60f));
                ms.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-20f));
                ms.scale(12f, 12f, 12f);
                BakedModel model = ir.getModel(held, mc.world, p, p.getId());
                ir.renderItem(held, ModelTransformationMode.THIRD_PERSON_RIGHT_HAND, false, ms, consumers,
                        0xF000F0, OverlayTexture.DEFAULT_UV, model);
                ms.pop();
            }
            ItemStack off = p.getOffHandStack();
            if (!off.isEmpty()) {
                ms.push();
                ms.translate(-4.8f, 14.0f, -3.6f);
                ms.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-p.handSwingProgress * 60f));
                ms.multiply(RotationAxis.POSITIVE_X.rotationDegrees(-45f));
                ms.scale(12f, 12f, 12f);
                BakedModel model = ir.getModel(off, mc.world, p, p.getId());
                ir.renderItem(off, ModelTransformationMode.THIRD_PERSON_LEFT_HAND, true, ms, consumers,
                        0xF000F0, OverlayTexture.DEFAULT_UV, model);
                ms.pop();
            }
            ms.pop();
            if (consumers instanceof VertexConsumerProvider.Immediate imm) {
                imm.draw();
            }
        }
    }

    private static Matrix4f partMatrix(String part, float swing, float bob) {
        // keep the whole model rigid so upper and lower body never separate
        return new Matrix4f();
    }
}
