#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 pixel = 1.0 / vec2(textureSize(InSampler, 0));
#ifdef VERTICAL
    vec2 axis = vec2(0.0, pixel.y);
#else
    vec2 axis = vec2(2.0 * pixel.x, 0.0);
#endif
    vec3 sum = vec3(0.0);
    float total = 0.0;
    for (int i = -10; i <= 10; ++i) {
        float w = exp(-float(i * i) / 30.0);
        sum += texture(InSampler, texCoord + axis * float(i)).rgb * w;
        total += w;
    }
#ifdef VERTICAL
    fragColor = vec4(1.35 * sum / total, 1.0);
#else
    fragColor = vec4(sum / total, 1.0);
#endif
}
