package music.visualizer.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;

// Applies the same opacity and daylight response to every style, including rainbow vertices.
record LayerColor(VertexConsumer out, double opacity, double brightness) implements VertexConsumer {
    static int adjust(int color, double opacity, double brightness) {
        return (int) Math.round((color >>> 24) * opacity) << 24
                | (int) Math.round((color >> 16 & 255) * brightness) << 16
                | (int) Math.round((color >> 8 & 255) * brightness) << 8
                | (int) Math.round((color & 255) * brightness);
    }

    public VertexConsumer addVertex(float x, float y, float z) { out.addVertex(x, y, z); return this; }
    public VertexConsumer setColor(int color) { out.setColor(adjust(color, opacity, brightness)); return this; }
    public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(a << 24 | r << 16 | g << 8 | b); }
    public VertexConsumer setLineWidth(float w) { out.setLineWidth(w); return this; }
    public VertexConsumer setNormal(float x, float y, float z) { out.setNormal(x,y,z); return this; }
    public VertexConsumer setUv(float u, float v) { out.setUv(u,v); return this; }
    public VertexConsumer setUv1(int u, int v) { out.setUv1(u,v); return this; }
    public VertexConsumer setUv2(int u, int v) { out.setUv2(u,v); return this; }
    public VertexConsumer setUv3(float u, float v) { out.setUv3(u,v); return this; }
}
