import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'edit.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// 切 — frame the wallpaper: drag to pan, pinch to zoom. The live preview is
/// the real scene, so the cutout and the clock are seen exactly as they'll be.
class CropPage extends StatefulWidget {
  const CropPage({super.key});
  @override
  State<CropPage> createState() => _CropPageState();
}

class _CropPageState extends State<CropPage> {
  late double x = Store.cfg.value.wallX, y = Store.cfg.value.wallY, zoom = Store.cfg.value.wallZoom;
  double _z0 = 1;
  Size? img; // the wallpaper's pixel size, so a drag moves it 1:1 with the finger

  @override
  void initState() {
    super.initState();
    final w = Store.cfg.value.wall;
    final prov = w == null ? const AssetImage('assets/wall/wall.jpg') as ImageProvider : FileImage(File(w));
    late final ImageStreamListener l;
    final st = prov.resolve(ImageConfiguration.empty);
    l = ImageStreamListener((i, _) {
      if (mounted) setState(() => img = Size(i.image.width.toDouble(), i.image.height.toDouble()));
      st.removeListener(l);
    });
    st.addListener(l);
  }

  /// Alignment runs -1..1 across the part of the picture that hangs off screen,
  /// so one pixel of drag is 2/overflow of alignment.
  double _per(double screen, double imgSide, double cover) {
    final over = imgSide * cover - screen;
    return over < 1 ? 0 : 2 / over;
  }

  @override
  Widget build(BuildContext context) {
    final size = MediaQuery.sizeOf(context);
    final c = Store.cfg.value;
    final p = c.pal;
    // parallax off while framing: the picture must hold still under the finger
    final preview = c.copy(wallX: x, wallY: y, wallZoom: zoom, parallax: 0);
    return Scaffold(
      body: Stack(
        children: [
          Positioned.fill(
            child: GestureDetector(
              onScaleStart: (_) => _z0 = zoom,
              onScaleUpdate: (d) => setState(() {
                zoom = (_z0 * d.scale).clamp(1.0, 3.0);
                // finger right → show more of the left: alignment moves the other way
                final i = img ?? size;
                final cover = (size.width / i.width > size.height / i.height ? size.width / i.width : size.height / i.height) * zoom;
                x = (x - d.focalPointDelta.dx * _per(size.width, i.width, cover)).clamp(-1.0, 1.0);
                y = (y - d.focalPointDelta.dy * _per(size.height, i.height, cover)).clamp(-1.0, 1.0);
              }),
              child: DepthScene(
                cfg: preview,
                middle: Stack(
                  children: [
                    Positioned(
                      top: size.height * c.clockY,
                      left: 0,
                      right: 0,
                      child: PalScope(
                        pal: p,
                        child: BigClock(style: c.clockStyle, scale: c.clockScale),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
          Positioned(
            left: 12,
            right: 12,
            bottom: MediaQuery.paddingOf(context).bottom + 12,
            child: Panel(
              alpha: 0.8,
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                children: [
                  EditTool(
                    glyph: '戻',
                    label: 'reset',
                    onTap: () => setState(() {
                      x = 0;
                      y = 0;
                      zoom = 1;
                    }),
                  ),
                  EditTool(glyph: '消', label: 'cancel', onTap: () => Navigator.pop(context)),
                  EditTool(
                    glyph: '完',
                    label: 'done',
                    strong: true,
                    onTap: () {
                      HapticFeedback.mediumImpact();
                      Store.set(Store.cfg.value.copy(wallX: x, wallY: y, wallZoom: zoom));
                      Navigator.pop(context);
                    },
                  ),
                ],
              ),
            ),
          ),
          Positioned(
            top: safeTop(context) + 10,
            left: 0,
            right: 0,
            child: Center(
              child: Panel(
                alpha: 0.7,
                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                child: Text(
                  'drag to move · pinch to zoom · ${zoom.toStringAsFixed(1)}×',
                  style: R.mono(11, color: p.fg),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
