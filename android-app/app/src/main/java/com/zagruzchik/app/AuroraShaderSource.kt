package com.zagruzchik.app

/**
 * Исходник AGSL-шейдера спирали SoundAura (API 33+).
 * Вынесен из CosmicAuroraHeaderView.kt, чтобы не раздувать основной View.
 */
internal object AuroraShaderSource {
        internal const val AGSL_AURORA_SHADER: String = """
            uniform float2 u_res;
            uniform float u_time;
            uniform float u_bass;
            uniform float u_mid;
            uniform float u_high;
            uniform float2 u_cam;
            uniform float2 u_touch;
            uniform float u_touch_force;
            uniform float2 u_drag;
            uniform float u_player_mode;
            uniform float u_note;
            uniform float u_octaves;
            uniform float u_film;
            uniform float3 u_col1;
            uniform float3 u_col2;
            uniform float3 u_col3;
            uniform float3 u_col4;
            uniform float3 u_col5;
            uniform float3 u_col6;

            // build 257: цвет луча с потолком яркости. Раньше лучи
            // складывались аддитивно в один смешанный цвет и высветлялись
            // к белому: в обложке 5-9 цветов, в узоре белый + один, а
            // перекрытия лучей не читались (у Danil зрение минус десять).
            // Теперь каждый луч — свой цвет палитры, яркость ограничена,
            // оттенок сохраняется, белый луч остаётся мягким серо-белым.
            float3 rayColor(float3 c) {
                float mx = max(c.r, max(c.g, c.b));
                float cap = 0.82;
                return c * (cap / max(mx, cap));
            }

            float hash(float2 p) {
                return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
            }

            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * (3.0 - 2.0 * f);
                return mix(
                    mix(hash(i + float2(0.0, 0.0)), hash(i + float2(1.0, 0.0)), u.x),
                    mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x),
                    u.y
                );
            }

            float fbm(float2 p) {
                float value = 0.0;
                float amp = 0.5;
                float2x2 rot = float2x2(0.80, 0.60, -0.60, 0.80);
                // u_octaves: 3 с build 254 (дым слабый, спираль аналитическая).
                for (int i = 0; i < 5; i++) {
                    if (float(i) >= u_octaves) break;
                    value += amp * noise(p);
                    p = rot * p * 2.02;
                    amp *= 0.5;
                }
                // Нормировка: при 3 октавах яркость та же, что при 5.
                return value / max(1.0 - 2.0 * amp, 0.001);
            }

            half4 main(float2 fragCoord) {
                float2 safeRes = max(u_res, float2(1.0, 1.0));
                float2 uv = float2(fragCoord.x / safeRes.x, 1.0 - fragCoord.y / safeRes.y);
                float2 p = (float2(fragCoord.x, safeRes.y - fragCoord.y) - 0.5 * safeRes) / min(safeRes.x, safeRes.y);

                // Visceral bass kick depth zoom in full-screen player mode
                p *= (1.0 - u_bass * 0.14 * u_player_mode);

                // Build 256: ОДИН фон на весь экран. Слоя конечной высоты
                // больше нет, поэтому нечему давать серую полосу на границе.
                // Координаты сжимаем по вертикали, чтобы спираль жила в
                // верхней части экрана, а книзу внутри того же шейдера
                // плавно сходила в тёмный тон палитры.
                p.y *= mix(0.52, 1.0, u_player_mode);
                p.y -= (1.0 - u_player_mode) * 0.28;
                // Camera pan + scroll parallax (ход маленький, непрерывный)
                p += u_cam;

                // 100% singularity-free liquid smoke wake displacement (zero pinch, zero vortex)
                float2 toTouch = uv - u_touch;
                float g = exp(-dot(toTouch, toTouch) * 6.5) * u_touch_force;
                p -= u_drag * g * 0.48;

                float t = u_time * 0.62; // build 256: живая скорость, было 0.36
                float breath = sin(t * 1.3 + p.x * 2.2 + p.y);
                p += float2(0.042 * breath * (1.0 + u_mid), 0.052 * cos(t + p.x * 2.1) * (1.0 + u_high));
                p += (0.085 + 0.136 * u_bass) * float2(sin(p.y * 4.1 + t * 2.2), cos(p.x * 3.6 - t * 1.9));

                // Domain-warping smoke
                float2 q = float2(
                    fbm(p * 1.4 + float2(0.0, t * 0.6)),
                    fbm(p * 1.4 + float2(5.2, 1.3 - t * 0.5))
                );
                float2 r = float2(
                    fbm(p * 1.6 + 3.2 * q + float2(1.7 + u_bass * (0.45 + 0.35 * u_player_mode), 9.2 + t * 0.4)),
                    fbm(p * 1.6 + 3.2 * q + float2(8.3 - t * 0.35, 2.8 + u_mid * (0.35 + 0.30 * u_player_mode)))
                );
                float f = clamp((q.x + q.y + r.x + r.y) * 0.25, 0.0, 1.0); // build 259: пятый fbm убран, дым — след
                float smoke = smoothstep(0.18, 0.92, f);
                float body = smoothstep(0.05, 0.8, uv.y);
                smoke *= 1.0 + u_bass * body * 0.14;
                p.x += u_mid * 0.19 * sin(t * 2.3 + uv.y * 5.0);
                p.y += u_high * 0.105 * cos(uv.x * 6.0 - t * 1.8);

                // Infinite endless scroll ribbons: anchored vertically in viewport via smooth wave breathing,
                // while domain-warped smoke (p += u_cam) and ribbon wave phase travel infinitely with scroll!
                float scrollBreath = sin(u_cam.y * 0.75) * 0.10;
                float2 pRibbon = p - float2(u_cam.x, u_cam.y - scrollBreath);
                // Build 252: на главной спираль круче изгибается (наклон и частота выше),
                // в плеере прежний характер.
                float diag = pRibbon.y - pRibbon.x * mix(0.62, 0.56, u_player_mode);
                float midSway = u_mid * (0.12 + 0.18 * u_player_mode);
                // Build 268: чёткая скрученная спираль с тёмным воздухом между витками (вдвое меньше fbm-размазывания).
                float w1 = sin(p.x * mix(3.4, 3.0, u_player_mode) + t * 1.65 + u_cam.y * 1.15 + q.x * 1.05) * (mix(0.30, 0.26, u_player_mode) + u_bass * (0.14 + 0.12 * u_player_mode) + midSway * 0.4 + u_touch_force * 0.14);
                float wave1 = exp(-abs(diag - w1 + 0.09) * (mix(10.5, 10.0, u_player_mode) - u_bass * mix(2.6, 2.8, u_player_mode) - u_touch_force * 1.4));

                float w2 = cos(p.x * mix(4.2, 3.8, u_player_mode) - t * 1.45 - u_cam.y * 0.95 + r.y * 1.15) * (mix(0.26, 0.23, u_player_mode) + midSway + u_touch_force * 0.12);
                float wave2 = exp(-abs(diag - w2 - 0.15) * (mix(11.5, 11.0, u_player_mode) - u_high * mix(2.8, 3.0, u_player_mode) - u_touch_force * 1.5));

                float w3 = sin(p.x * 5.6 - t * 2.0 + r.x * 1.35) * 0.20;
                float wave3 = exp(-abs(diag - w3 - 0.02) * 13.5) * mix(1.0, 0.72, u_player_mode);

                float w4 = cos(p.x * 6.5 + t * 1.55 + r.y * 1.1) * 0.17;
                float wave4 = exp(-abs(diag - w4 + 0.22) * 14.5);
                float w5 = sin(p.x * 4.8 - t * 1.15 + q.y * 1.25) * 0.23;
                float wave5 = exp(-abs(diag - w5 - 0.26) * 11.5);

                float ribbons = clamp(wave1 * 0.95 + wave2 * 0.85 + wave3 * 0.52, 0.0, 1.55);

                // Color composition
                float3 baseBg = float3(0.027, 0.024, 0.059);
                float scrollHue = 0.5 + 0.5 * sin(u_cam.y * 0.42);
                float3 smokeCol = mix(u_col1, u_col2, clamp(length(q) * 0.85 * (0.75 + 0.45 * scrollHue), 0.0, 1.0));
                smokeCol = mix(smokeCol, u_col3, clamp(r.x * r.y * 1.15 + u_high * 0.25 + (1.0 - scrollHue) * 0.18, 0.0, 1.0));

                float3 col = baseBg;
                // Дым сведён к тончайшему следу — видна именно спираль.
                col += smokeCol * smoke * (mix(0.005, 0.010, u_player_mode) + u_bass * mix(0.004, 0.014, u_player_mode) + u_touch_force * mix(0.008, 0.016, u_player_mode));
                float pulse = 1.0 + u_bass * 0.34 + u_mid * 0.16 + u_high * 0.08 + 0.04 * sin(t * 2.4);
                float rayGain = pulse * (mix(1.04, 0.92, u_player_mode) + u_mid * (0.28 + 0.24 * u_player_mode) + u_high * (0.22 + 0.10 * u_player_mode) + u_touch_force * 0.42 + g * 0.16);
                float g1 = pow(wave1, 2.8);
                float g2 = pow(wave2, 2.8);
                float g3 = pow(wave3, 1.55);
                float g4 = pow(wave4, 1.8);
                float g5 = pow(wave5, 1.8);
                col += rayColor(u_col1) * g1 * 1.18 * rayGain;
                col += rayColor(u_col2) * g2 * 0.98 * rayGain;
                col += rayColor(u_col3) * g3 * 0.50 * rayGain;
                col += rayColor(u_col4) * g4 * 0.28 * rayGain;
                col += rayColor(u_col5) * g5 * 0.22 * rayGain;
                col += rayColor(u_col6) * g4 * u_note * 0.30;
                // Насыщенное ядро без молочно-белого пересвета.
                col += mix(rayColor(u_col1), vec3(1.0), 0.22) * pow(wave1, 8.0) * 0.35 * rayGain;
                col += mix(rayColor(u_col2), vec3(1.0), 0.22) * pow(wave2, 8.0) * 0.32 * rayGain;
                float sheen = pow(clamp(ribbons * 0.50, 0.0, 1.0), 2.5);
                col += mix(u_col3, u_col2, 0.45) * sheen * (mix(0.03, 0.05, u_player_mode) + u_high * mix(0.04, 0.08, u_player_mode) + u_note * mix(0.12, 0.20, u_player_mode));
                col = col / (1.0 + col * mix(0.20, 0.44, u_player_mode));

                float3 avgCol = (u_col1 + u_col2 + u_col3 + u_col4 + u_col5 + u_col6) / 6.0;
                float lumaAvg = dot(avgCol, float3(0.2126, 0.7152, 0.0722));
                float3 desat = mix(avgCol, float3(lumaAvg), 0.35);
                float toneStrength = mix(0.03, 0.075, uv.y);
                float3 tailCol = baseBg * (1.0 - toneStrength) + desat * toneStrength;
                float fade = smoothstep(mix(0.32, 0.0, u_player_mode), mix(0.84, 0.45, u_player_mode), uv.y);
                col = mix(tailCol, min(col, float3(1.0)), fade);
                // Бесшовная мягкая виньетка читаемости под заголовками сверху слева (без рамок и полос).
                float2 titleAnchor = float2(0.18, 0.88);
                float titleMask = exp(-dot((uv - titleAnchor) * float2(1.4, 2.2), (uv - titleAnchor) * float2(1.4, 2.2)) * 3.2);
                col = mix(col, baseBg, titleMask * 0.42 * (1.0 - u_player_mode));
                // Мягкое затемнение нижней зоны плеера для читаемости названия, волны и текста песни.
                float playerBottomScrim = smoothstep(0.48, 0.06, uv.y) * 0.64 * u_player_mode;
                col = mix(col, baseBg, playerBottomScrim);
                float filmAmt = u_film * 0.22 * smoothstep(0.85, 0.25, uv.y);
                col = mix(col, baseBg, filmAmt);

                // Compress only bright peaks. One multiplier keeps the artwork hue intact.
                float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
                // Build 252: порог сжатия яркости на главной поднят (0.19/0.11 -> 0.42/0.30),
                // иначе спираль физически не могла стать ярче ~0.30 по светлоте.
                float knee = mix(0.42, 0.32, u_player_mode);
                float room = mix(0.30, 0.17, u_player_mode);
                float excess = max(luma - knee, 0.0);
                col *= (min(luma, knee) + room * excess / (room + excess)) / max(luma, 0.0001);
                return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
            }
        """
}
