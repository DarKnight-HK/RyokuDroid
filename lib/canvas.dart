import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'theme.dart';

/// 置 — free placement for the clock and widgets, on home and lock alike.
///
/// Each placed thing is wrapped in an [EditFrame]: its frame is painted around
/// its own ink-tight box, so the frame and the touch area are the size of what
/// is drawn. One [EditLayer] over the scene does all the touch handling from
/// those boxes: drag anywhere (snapping to the centre line and to the other
/// widgets, with a guide and a tick), pinch or pull the corner knob to resize,
/// tap to open its options, × to remove.

enum _Part { body, remove, knob, left, right, bottom }

/// Frame geometry, shared by the painter and the hit test.
const _out = 8.0; // frame sits this far outside the box
const _badge = 11.0; // × and knob radius

class CanvasCtl extends ChangeNotifier {
  final _keys = <String, GlobalKey>{};
  GlobalKey keyOf(String id) => _keys.putIfAbsent(id, () => GlobalKey(debugLabel: 'place:$id'));

  String? _sel;
  String? get sel => _sel;
  set sel(String? id) {
    if (id == _sel) return;
    _sel = id;
    notifyListeners();
  }

  /// Live spot (centre x, top y fractions) and size while a finger is down.
  final live = <String, Offset>{};
  final liveScale = <String, double>{};
  final liveStretch = <String, Offset>{}; // width × height while an edge is pulled

  /// Snap guides being shown, in canvas px.
  final guides = ValueNotifier<({double? x, double? y})>((x: null, y: null));

  void changed() => notifyListeners();

  /// Box of [id] in [canvas] coordinates, or null when it isn't on screen.
  Rect? rectOf(String id, RenderBox canvas) {
    final ro = _keys[id]?.currentContext?.findRenderObject();
    if (ro is! RenderBox || !ro.attached || !ro.hasSize) return null;
    try {
      return MatrixUtils.transformRect(ro.getTransformTo(canvas), Offset.zero & ro.size);
    } catch (_) {
      return null;
    }
  }
}

/// Lays a placed thing out at its spot ([at]: centre x, top y, as fractions
/// of the area) and nudges it so the whole box stays on screen: a clock that
/// grows (a bigger style, a theme) never runs off an edge, wherever its
/// centre was saved. Only the child takes touches.
class PlacedAt extends StatelessWidget {
  const PlacedAt({super.key, required this.at, required this.child, this.margin = 12});
  final Offset at;
  final double margin;
  final Widget child;

  @override
  Widget build(BuildContext context) =>
      Positioned.fill(child: CustomSingleChildLayout(delegate: _AtDelegate(at, margin), child: child));
}

class _AtDelegate extends SingleChildLayoutDelegate {
  _AtDelegate(this.at, this.margin);
  final Offset at;
  final double margin;

  @override
  BoxConstraints getConstraintsForChild(BoxConstraints c) =>
      BoxConstraints(maxWidth: max(0, c.maxWidth - 2 * margin), maxHeight: c.maxHeight);

  @override
  Offset getPositionForChild(Size size, Size child) => Offset(
    (at.dx * size.width - child.width / 2).clamp(margin, max(margin, size.width - margin - child.width)),
    (at.dy * size.height).clamp(0, max(0, size.height - child.height)),
  );

  @override
  bool shouldRelayout(_AtDelegate o) => o.at != at || o.margin != margin;
}

/// Wraps one placed thing; while [editing] it paints its frame (and × / knob).
class EditFrame extends StatelessWidget {
  const EditFrame({
    super.key,
    required this.ctl,
    required this.id,
    required this.editing,
    required this.child,
    this.removable = true,
  });
  final CanvasCtl ctl;
  final String id;
  final bool editing, removable;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return KeyedSubtree(
      key: ctl.keyOf(id),
      child: CustomPaint(
        foregroundPainter: editing ? _FramePainter(p, ctl.sel == id, removable) : null,
        child: child,
      ),
    );
  }
}

class _FramePainter extends CustomPainter {
  _FramePainter(this.p, this.on, this.removable);
  final Pal p;
  final bool on, removable;

  @override
  void paint(Canvas c, Size size) {
    final r = RRect.fromRectAndRadius((Offset.zero & size).inflate(_out), const Radius.circular(16));
    if (on) c.drawRRect(r, Paint()..color = p.primary.withValues(alpha: 0.10));
    c.drawRRect(
      r,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = on ? 2 : 1.2
        ..color = p.primary.withValues(alpha: on ? 0.95 : 0.5),
    );
    if (removable) {
      final o = r.outerRect.topLeft;
      c.drawCircle(o, _badge, Paint()..color = p.bg.withValues(alpha: 0.92));
      c.drawCircle(
        o,
        _badge,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 1.2
          ..color = p.muted.withValues(alpha: 0.7),
      );
      final x = Paint()
        ..color = p.fg
        ..strokeWidth = 1.8
        ..strokeCap = StrokeCap.round;
      c.drawLine(o + const Offset(-4, -4), o + const Offset(4, 4), x);
      c.drawLine(o + const Offset(4, -4), o + const Offset(-4, 4), x);
    }
    // edge pills on the selected one (on every frame they crowd small widgets)
    if (on) {
      // edge handles: pull a side for width, the bottom for height
      final o = r.outerRect;
      final fill = Paint()..color = p.primary;
      final edge = Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.5
        ..color = p.bg;
      for (final (at, w, h) in [(o.centerLeft, 8.0, 30.0), (o.centerRight, 8.0, 30.0), (o.bottomCenter, 30.0, 8.0)]) {
        final pill = RRect.fromRectAndRadius(Rect.fromCenter(center: at, width: w, height: h), const Radius.circular(4));
        c.drawRRect(pill, fill);
        c.drawRRect(pill, edge);
      }
    }
    {
      // the resize knob is on every frame, so resizing never has to be found
      final k = r.outerRect.bottomRight;
      c.drawCircle(k, _badge, Paint()..color = p.primary.withValues(alpha: on ? 1 : 0.75));
      final a = Paint()
        ..color = p.bg
        ..strokeWidth = 1.8
        ..strokeCap = StrokeCap.round;
      c.drawLine(k + const Offset(-4, -4), k + const Offset(4, 4), a);
      c.drawLine(k + const Offset(4, 4), k + const Offset(4, 0), a);
      c.drawLine(k + const Offset(4, 4), k + const Offset(0, 4), a);
      c.drawLine(k + const Offset(-4, -4), k + const Offset(-4, 0), a);
      c.drawLine(k + const Offset(-4, -4), k + const Offset(0, -4), a);
    }
  }

  @override
  bool shouldRepaint(_FramePainter o) => o.on != on || o.p != p || o.removable != removable;
}

/// Touch handling for everything placed under it. Only claims touches that
/// land on a placed thing (or its × / knob), so the rest of the screen keeps
/// working: pages still swipe, empty taps still reach the scene.
class EditLayer extends StatefulWidget {
  const EditLayer({
    super.key,
    required this.ctl,
    required this.ids,
    required this.scaleOf,
    required this.stretchOf,
    required this.onPlace,
    required this.onScale,
    required this.onStretch,
    required this.onTap,
    required this.onRemove,
    this.fixed = const {},
    this.top = 0.04,
    this.bottom = 0.9,
    this.minScale = 0.5,
    this.maxScale = 2.5,
  });
  final CanvasCtl ctl;
  final List<String> ids; // placed things, front to back doesn't matter
  final Set<String> fixed; // can't be removed
  final double Function(String id) scaleOf;
  final Offset Function(String id) stretchOf; // width × height stretch
  final void Function(String id, Offset s) onStretch;
  final void Function(String id, Offset at) onPlace; // centre x, top y fractions
  final void Function(String id, double s) onScale;
  final void Function(String id) onTap;
  final void Function(String id) onRemove;
  final double top, bottom; // allowed band, screen fractions
  final double minScale, maxScale;

  @override
  State<EditLayer> createState() => _EditLayerState();
}

class _EditLayerState extends State<EditLayer> {
  RenderBox? get _box => context.findRenderObject() as RenderBox?;

  // the gesture in flight
  String? _id;
  _Part? _part;
  Rect? _r0; // its box at the start
  Offset _p0 = Offset.zero; // first finger, canvas px
  double _s0 = 1;
  Offset _st0 = const Offset(1, 1);
  bool _moved = false;
  bool _pinching = false;
  int _pointers = 0;

  CanvasCtl get ctl => widget.ctl;

  @override
  void initState() {
    super.initState();
    ctl.addListener(_excludeSoon);
    _excludeSoon();
    // start with the clock picked, its handles out, so the first thing seen
    // is that it can be moved and sized
    if (ctl.sel == null && widget.ids.contains('clock')) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && ctl.sel == null) ctl.sel = 'clock';
      });
    }
  }

  @override
  void didUpdateWidget(EditLayer old) {
    super.didUpdateWidget(old);
    _excludeSoon();
  }

  @override
  void dispose() {
    ctl.removeListener(_excludeSoon);
    Native.gestureExclude(const []);
    super.dispose();
  }

  // Side handles sit near the screen edges, right where Android's back swipe
  // starts: tell the system to leave those spots to us while editing.
  List<Rect> _excluded = const [];
  bool _excludeQueued = false;
  void _excludeSoon() {
    if (_excludeQueued) return;
    _excludeQueued = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _excludeQueued = false;
      if (!mounted) return;
      final box = _box;
      if (box == null || !box.hasSize) return;
      final w = box.size.width;
      final rects = <Rect>[];
      for (final id in widget.ids) {
        final r = ctl.rectOf(id, box);
        if (r == null) continue;
        final f = r.inflate(_out);
        for (final at in [f.centerLeft, f.centerRight, f.bottomRight, f.topLeft]) {
          if (at.dx > 56 && at.dx < w - 56) continue; // nowhere near an edge
          final g = box.localToGlobal(at);
          rects.add(Rect.fromCenter(center: g, width: 64, height: 64));
        }
      }
      if (listEquals(rects, _excluded)) return;
      _excluded = rects;
      Native.gestureExclude(rects);
    });
  }

  /// What sits under [pos]: the selected one first, then the smallest.
  (String, _Part)? _hit(Offset pos) {
    final box = _box;
    if (box == null) return null;
    (String, _Part)? best;
    var area = double.infinity;
    final order = [if (ctl.sel != null && widget.ids.contains(ctl.sel)) ctl.sel!, ...widget.ids.where((i) => i != ctl.sel)];
    for (final id in order) {
      final r = ctl.rectOf(id, box);
      if (r == null) continue;
      final f = r.inflate(_out);
      if ((pos - f.bottomRight).distance < _badge + 12) return (id, _Part.knob);
      if (id == ctl.sel) {
        if ((pos - f.centerLeft).distance < 22) return (id, _Part.left);
        if ((pos - f.centerRight).distance < 22) return (id, _Part.right);
        if ((pos - f.bottomCenter).distance < 22) return (id, _Part.bottom);
      }
      if (!widget.fixed.contains(id) && (pos - f.topLeft).distance < _badge + 10) return (id, _Part.remove);
      // small things get a finger-sized target
      final t = Rect.fromCenter(center: f.center, width: max(f.width, 48), height: max(f.height, 48));
      if (t.contains(pos)) {
        if (id == ctl.sel) return (id, _Part.body);
        final a = r.width * r.height;
        if (a < area) {
          area = a;
          best = (id, _Part.body);
        }
      }
    }
    return best;
  }

  bool _claims(Offset pos) => _pointers > 0 || _hit(pos) != null;

  void _down(PointerDownEvent e) {
    _pointers++;
    if (_pointers > 1) return; // second finger: a pinch on the current target
    final h = _hit(e.localPosition);
    _id = h?.$1;
    _part = h?.$2;
    _p0 = e.localPosition;
    _moved = false;
    _pinching = false;
    _atLimit = false;
    final box = _box;
    _r0 = _id == null || box == null ? null : ctl.rectOf(_id!, box);
    _s0 = _id == null ? 1 : widget.scaleOf(_id!);
    _st0 = _id == null ? const Offset(1, 1) : widget.stretchOf(_id!);
  }

  void _up(PointerEvent e) {
    _pointers = max(0, _pointers - 1);
    if (_pointers > 0) return;
    final id = _id;
    if (id != null) {
      if (!_moved && !_pinching) {
        HapticFeedback.selectionClick();
        if (_part == _Part.remove) {
          ctl.sel = null;
          widget.onRemove(id);
        } else {
          ctl.sel = id;
          widget.onTap(id);
        }
      } else {
        _commit(id);
      }
    }
    _id = null;
    ctl.guides.value = (x: null, y: null);
  }

  /// Width/height stretch limits: each on its own, and of one against the other.
  static const _stretch = (0.6, 2.2);
  static const _ratio = (0.75, 1.6); // height ÷ width, against how it was drawn

  bool _atLimit = false;

  /// clamp that tolerates bounds which cross (an old saved stretch can make
  /// them): the lower one wins.
  static double _between(double v, double lo, double hi) => max(lo, min(v, hi));

  /// A tick the moment a handle reaches its limit, not on every frame there.
  void _limit(bool hit) {
    if (hit && !_atLimit) HapticFeedback.selectionClick();
    _atLimit = hit;
  }

  /// Size from the knob or a pinch, kept between the limits and on screen.
  void _setScale(String id, double want, Rect r0, Size size) {
    final fit = _s0 * (size.width - 12) / max(r0.width, 1); // as wide as the screen, no wider
    final s = _between(want, widget.minScale, min(widget.maxScale, fit));
    _limit((s - want).abs() > 0.001);
    ctl.liveScale[id] = s;
    ctl.changed();
  }

  void _commit(String id) {
    final at = ctl.live[id], s = ctl.liveScale[id], st = ctl.liveStretch[id];
    if (at != null) widget.onPlace(id, at);
    if (s != null) widget.onScale(id, s);
    if (st != null) widget.onStretch(id, st);
    // the saved values are in place from the next build on
    WidgetsBinding.instance.addPostFrameCallback((_) {
      ctl.live.remove(id);
      ctl.liveScale.remove(id);
      ctl.liveStretch.remove(id);
      ctl.changed();
    });
  }

  void _move(PointerMoveEvent e) {
    final id = _id, r0 = _r0, box = _box;
    if (id == null || r0 == null || box == null || _pointers > 1 || _pinching) return;
    final d = e.localPosition - _p0;
    if (!_moved && d.distance < 6) return;
    if (!_moved) {
      _moved = true;
      ctl.sel = id;
    }
    final size = box.size;
    if (_part == _Part.knob) {
      // the knob pulls away from the centre: grow by the ratio of distances
      final c = r0.center;
      final k0 = (r0.inflate(_out).bottomRight - c).distance;
      final k1 = (e.localPosition - c).distance;
      _setScale(id, _s0 * k1 / max(k0, 1), r0, size);
      return;
    }
    if (_part == _Part.left || _part == _Part.right || _part == _Part.bottom) {
      // it stays centred on x and hangs from its top: a side moves both
      // sides apart, the bottom only itself
      // Width and height may drift apart only so far (_ratio), and neither
      // beyond _stretch, so a face keeps its shape; the edge stops at the
      // limit with a tick instead of squashing the widget flat.
      var sx = _st0.dx, sy = _st0.dy;
      double want;
      if (_part == _Part.bottom) {
        want = _st0.dy * (r0.height + d.dy) / r0.height;
        sy = _between(want, max(_stretch.$1, sx * _ratio.$1), min(_stretch.$2, sx * _ratio.$2));
      } else {
        final grow = (_part == _Part.right ? d.dx : -d.dx) * 2;
        final room = (size.width - 12) / (r0.width / _st0.dx); // widest that still fits the screen
        want = _st0.dx * (r0.width + grow) / r0.width;
        sx = _between(want, max(_stretch.$1, sy / _ratio.$2), min(_stretch.$2, min(room, sy / _ratio.$1)));
      }
      _limit((want - (_part == _Part.bottom ? sy : sx)).abs() > 0.001);
      ctl.liveStretch[id] = Offset(sx, sy);
      ctl.changed();
      return;
    }
    var r = r0.shift(d);
    // keep it on screen, inside the allowed band
    final dx = r.left < 6 ? 6 - r.left : (r.right > size.width - 6 ? size.width - 6 - r.right : 0.0);
    final lo = widget.top * size.height, hi = widget.bottom * size.height;
    final dy = r.top < lo ? lo - r.top : (r.bottom > hi ? hi - r.bottom : 0.0);
    r = r.shift(Offset(dx, dy));
    // snap: centre line, then the other widgets' centres and edges
    double? gx, gy;
    const near = 10.0;
    final xs = <double>[size.width / 2];
    final ys = <double>[];
    for (final o in widget.ids) {
      if (o == id) continue;
      final q = ctl.rectOf(o, box);
      if (q == null) continue;
      xs.add(q.center.dx);
      ys.addAll([q.top, q.bottom, q.center.dy]);
    }
    for (final x in xs) {
      if ((r.center.dx - x).abs() < near) {
        r = r.shift(Offset(x - r.center.dx, 0));
        gx = x;
        break;
      }
    }
    outer:
    for (final y in ys) {
      for (final mine in [r.top, r.bottom, r.center.dy]) {
        if ((mine - y).abs() < near * 0.8) {
          r = r.shift(Offset(0, y - mine));
          gy = y;
          break outer;
        }
      }
    }
    final g = ctl.guides.value;
    if ((gx != null && g.x == null) || (gy != null && g.y == null)) HapticFeedback.selectionClick();
    ctl.guides.value = (x: gx, y: gy);
    ctl.live[id] = Offset(r.center.dx / size.width, r.top / size.height);
    ctl.changed();
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return _HitOnly(
      claims: _claims,
      child: Listener(
        behavior: HitTestBehavior.opaque,
        onPointerDown: _down,
        onPointerMove: _move,
        onPointerUp: _up,
        onPointerCancel: _up,
        child: GestureDetector(
          behavior: HitTestBehavior.opaque,
          // two fingers: pinch the touched (or selected) one
          onScaleStart: (d) {
            if (d.pointerCount < 2) return;
            _id ??= ctl.sel;
            if (_id == null) return;
            _pinching = true;
            _s0 = widget.scaleOf(_id!);
            final box = _box;
            _r0 = box == null ? null : ctl.rectOf(_id!, box);
            _atLimit = false;
            ctl.sel = _id;
          },
          onScaleUpdate: (d) {
            if (d.pointerCount < 2 || _id == null) return;
            _pinching = true;
            final box = _box, r0 = _r0 ?? (box == null ? null : ctl.rectOf(_id!, box));
            if (box == null || r0 == null) return;
            _r0 ??= r0;
            _setScale(_id!, _s0 * d.scale, r0, box.size);
          },
          child: Stack(
            children: [
              Positioned.fill(
                child: IgnorePointer(
                  child: ValueListenableBuilder(
                    valueListenable: ctl.guides,
                    builder: (_, g, _) => CustomPaint(painter: _Guides(g.x, g.y, p.primary)),
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _Guides extends CustomPainter {
  _Guides(this.x, this.y, this.color);
  final double? x, y;
  final Color color;

  @override
  void paint(Canvas c, Size size) {
    final pt = Paint()
      ..color = color.withValues(alpha: 0.75)
      ..strokeWidth = 1;
    const dash = 6.0;
    if (x != null) {
      for (var v = 0.0; v < size.height; v += dash * 2) {
        c.drawLine(Offset(x!, v), Offset(x!, v + dash), pt);
      }
    }
    if (y != null) {
      for (var v = 0.0; v < size.width; v += dash * 2) {
        c.drawLine(Offset(v, y!), Offset(v + dash, y!), pt);
      }
    }
  }

  @override
  bool shouldRepaint(_Guides o) => o.x != x || o.y != y || o.color != color;
}

/// Takes part in hit testing only where [claims] says so.
class _HitOnly extends SingleChildRenderObjectWidget {
  const _HitOnly({required this.claims, super.child});
  final bool Function(Offset local) claims;
  @override
  RenderObject createRenderObject(BuildContext context) => _RenderHitOnly(claims);
  @override
  void updateRenderObject(BuildContext context, _RenderHitOnly r) => r.claims = claims;
}

class _RenderHitOnly extends RenderProxyBox {
  _RenderHitOnly(this.claims);
  bool Function(Offset local) claims;

  @override
  bool hitTest(BoxHitTestResult result, {required Offset position}) =>
      size.contains(position) && claims(position) && super.hitTest(result, position: position);
}
