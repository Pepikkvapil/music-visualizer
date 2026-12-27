package music.visualizer.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;

import java.util.BitSet;

// Project each mirrored ribbon quad onto the water, then clip to exposed water tiles.
// Coordinates stay relative to the anchor to preserve precision far from world origin.
final class WaterMirror implements VertexConsumer {
    static final int RANGE = 14;
    private static final int SIDE = 2*RANGE+1;
    static int index(int x, int z) { return (x+RANGE)*SIDE + z+RANGE; }
    final double y;
    // Signed normal axis. For glass, swap the wall normal with the vertical axis
    // so the same projection and tile clipper handle all four wall orientations.
    final int axis;
    private final BitSet wet;
    private final double[][] quad = new double[4][8], a = new double[12][8], b = new double[12][8];
    enum Kind { RIBBON, POINT, TEXTURE }
    private Kind kind;
    private int pointColor;
    private double projection;
    private PoseStack.Pose pose;
    private VertexConsumer out;
    private Vec3 camera;
    private double time, power;
    private int count;
    private boolean submerged;

    WaterMirror(double y, BitSet wet) { this(y,wet,0); }
    WaterMirror(double y, BitSet wet, int axis) { this.y=y; this.wet=wet; this.axis=axis; }

    boolean visibleFrom(Vec3 eye) {
        return (axis == 0 ? eye.y : Math.signum(axis)*(Math.abs(axis)==1 ? eye.x : eye.z)) > y+0.03;
    }

    void begin(PoseStack.Pose pose, VertexConsumer out, Vec3 camera, double time, double power) {
        begin(pose,out,camera,time,power,Kind.RIBBON);
    }

    void begin(PoseStack.Pose pose, VertexConsumer out, Vec3 camera, double time, double power, Kind kind) {
        this.kind=kind;
        this.pose=pose;
        this.out=out;
        this.camera=switch (Math.abs(axis)) {
            case 1 -> new Vec3(camera.y,Math.signum(axis)*camera.x,camera.z);
            case 2 -> new Vec3(camera.x,Math.signum(axis)*camera.z,camera.y);
            default -> camera;
        };
        this.time=time;
        this.power=power;
        count=0;
        submerged=false;
    }

    void end() {
        if (kind==Kind.TEXTURE && count==4 && !submerged) project();
        pose=null; out=null; camera=null;
    }

    @Override public VertexConsumer addVertex(float x, float height, float z) {
        if (kind==Kind.TEXTURE) {
            if (count==4) {
                if (!submerged) project();
                count=0;
                submerged=false;
            }
            count++;
        }
        if (Math.abs(axis)==1) {
            float old=x; x=height; height=Math.signum(axis)*old;
        } else if (Math.abs(axis)==2) {
            float old=z; z=height; height=Math.signum(axis)*old;
        }
        if (height <= y) { submerged=true; return this; }
        double t=(camera.y-y)/(camera.y-y+height-y);
        double px=camera.x+t*(x-camera.x), pz=camera.z+t*(z-camera.z);
        projection=t;
        double wave=axis==0 ? Math.sin(pz*12+time*2.7+px*2) + 0.45*Math.sin(px*18-time*3.1) : 0;
        if (kind==Kind.TEXTURE) wave*=0.22;
        double[] p=quad[kind==Kind.TEXTURE ? count-1 : count];
        p[0]=px+0.026*wave;
        p[1]=pz+0.013*wave;
        return this;
    }

    @Override public VertexConsumer setColor(int argb) {
        if (kind==Kind.POINT) { pointColor=argb; return this; }
        if (kind==Kind.TEXTURE) {
            var p=quad[count-1];
            p[2]=argb>>16&255; p[3]=argb>>8&255; p[4]=argb&255;
            p[7]=(argb>>>24)*power*0.78;
            return this;
        }
        double[] p=quad[count];
        double ripple=axis==0 ? 0.78+0.21*Math.sin(p[1]*18+p[0]*4-time*3) : 0.64;
        double f=power*ripple*(argb>>>24)/255.0;
        p[2]=(argb>>16 & 255)*f;
        p[3]=(argb>>8 & 255)*f;
        p[4]=(argb & 255)*f;
        if (++count == 4) {
            if (!submerged) project();
            count=0;
            submerged=false;
        }
        return this;
    }

    private void project() {
        int left=RANGE, right=-RANGE, near=RANGE, far=-RANGE;
        for (var p : quad) {
            int x=(int)Math.floor(p[0]), z=(int)Math.floor(p[1]);
            left=Math.min(x,left); right=Math.max(x,right);
            near=Math.min(z,near); far=Math.max(z,far);
        }
        left=Math.max(left,-RANGE); right=Math.min(right,RANGE);
        near=Math.max(near,-RANGE); far=Math.min(far,RANGE);
        for (int x=left;x<=right;x++) for (int z=near;z<=far;z++) {
            if (!wet.get(index(x,z))) continue;
            int n=clip(quad,4,a,0,x,true);
            n=clip(a,n,b,0,x+1,false);
            n=clip(b,n,a,1,z,true);
            n=clip(a,n,b,1,z+1,false);
            if (kind==Kind.TEXTURE && n>=3) {
                // Text pipelines cull back faces. Orient the clipped glyph towards the
                // viewer, leaving the UVs attached to the mirrored corners.
                double area=0;
                for (int i=0,j=n-1;i<n;j=i++) area+=b[j][0]*b[i][1]-b[i][0]*b[j][1];
                if (area*(axis==0 ? -1 : axis)<0) {
                    for(int i=0;i<n/2;i++) {
                        double[] temp=b[i]; b[i]=b[n-1-i]; b[n-1-i]=temp;
                    }
                }
            }
            // The final repeated vertex turns a quad into one triangle.
            for (int i=1;i+1<n;i+=2) {
                emit(b[0]); emit(b[i]); emit(b[i+1]); emit(b[Math.min(i+2,n-1)]);
            }
        }
    }

    private int clip(double[][] src, int n, double[][] dst, int axis, double edge, boolean lower) {
        if (n<3) return 0;
        int size=0;
        double[] prev=src[n-1];
        for (int i=0;i<n;i++) {
            double[] p=src[i];
            boolean inside=lower ? p[axis]>=edge : p[axis]<=edge;
            if (inside != (lower ? prev[axis]>=edge : prev[axis]<=edge)) {
                double t=(edge-prev[axis])/(p[axis]-prev[axis]);
                double[] crossing=dst[size++];
                for(int j=0;j<(kind==Kind.TEXTURE?8:5);j++) crossing[j]=prev[j]+t*(p[j]-prev[j]);
            }
            if (inside) System.arraycopy(p,0,dst[size++],0,kind==Kind.TEXTURE?8:5);
            prev=p;
        }
        return size;
    }

    private void emit(double[] p) {
        int color=(kind==Kind.TEXTURE?(int)p[7]:255)<<24 | (int)p[2]<<16 | (int)p[3]<<8 | (int)p[4];
        var vertex=position(p).setColor(color);
        if (kind==Kind.TEXTURE) vertex.setUv((float)p[5],(float)p[6]);
    }

    private VertexConsumer position(double[] p) {
        float u=(float)(p[0]-camera.x), n=(float)(y+0.008-camera.y), v=(float)(p[1]-camera.z);
        return switch (Math.abs(axis)) {
            case 1 -> out.addVertex(pose,Math.signum(axis)*n,u,v);
            case 2 -> out.addVertex(pose,u,v,Math.signum(axis)*n);
            default -> out.addVertex(pose,u,n,v);
        };
    }

    @Override public VertexConsumer setColor(int r,int g,int b,int a) { return setColor(a<<24 | r<<16 | g<<8 | b); }
    @Override public VertexConsumer setLineWidth(float w) {
        if (kind==Kind.POINT && !submerged) {
            var p=quad[0];
            int x=(int)Math.floor(p[0]), z=(int)Math.floor(p[1]);
            if (Math.abs(x)<=RANGE && Math.abs(z)<=RANGE && wet.get(index(x,z))) {
                int alpha=(int)((pointColor>>>24)*power*(axis==0?0.76:0.68));
                if (alpha>0) position(p).setColor(alpha<<24 | pointColor&0xFFFFFF)
                        .setLineWidth(Math.max(1f,(float)(w*Math.sqrt(projection))));
            }
        }
        submerged=false;
        return this;
    }
    @Override public VertexConsumer setNormal(float x,float y,float z) { return this; }
    @Override public VertexConsumer setUv(float u,float v) {
        if (kind==Kind.TEXTURE) { quad[count-1][5]=u; quad[count-1][6]=v; }
        return this;
    }
    @Override public VertexConsumer setUv1(int u,int v) { return this; }
    @Override public VertexConsumer setUv2(int u,int v) { return this; }
    @Override public VertexConsumer setUv3(float u,float v) { return this; }
}
