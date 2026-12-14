import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'control.dart';
import 'native.dart';
import 'widgets.dart';
import 'settings.dart';

/// Control center pulled down over another app (CcActivity). Same panel as on
/// home, over a dimmed backdrop of the palette instead of the wallpaper.
class CcOverlay extends StatefulWidget {
  const CcOverlay({super.key});
  @override
  State<CcOverlay> createState() => _CcOverlayState();
}

class _CcOverlayState extends State<CcOverlay> with SingleTickerProviderStateMixin {
  late final AnimationController a = AnimationController(vsync: this, duration: const Duration(milliseconds: 240));
  final key = GlobalKey<ControlCenterState>();
  double _h = 800;

  @override
  void initState() {
    super.initState();
    Native.onArg('ccOpen', (follow) => _open(follow: follow == true));
    // the finger is still on the status bar: the panel tracks it
    Native.onArg('ccDrag', (dy) => _drag((dy as num).toDouble() * 1.4));
    Native.onArg('ccDragEnd', (v) => _release((v as num).toDouble()));
    Native.on('ccClose', _close);
    // taken down natively (an app or the stock shade is opening): be closed next time
    Native.on('ccHidden', () {
      _closing = false;
      a.value = 0;
      key.currentState?.close();
    });
  }

  Future<void> _open({bool follow = false}) async {
    // open on the finger's frame; a palette change since last time lands a beat later
    _closing = false; // an interrupted close never completes its spring
    a.value = 0;
    if (!follow) springTo(a, 1);
    key.currentState?.open();
    Store.load();
  }

  Future<void> _close() async {
    // already on its way down: let that one finish
    if (_closing && a.isAnimating) return;
    _closing = true;
    try {
      // a touch mid-close stops the spring; its plain future would then never
      // complete and leave the panel half-open, holding focus, deaf to back
      await springTo(a, 0).orCancel;
    } on TickerCanceled {
      return;
    } finally {
      _closing = false;
    }
    key.currentState?.close();
    Native.ccDone();
  }

  double _y0 = 0;
  Duration _t0 = Duration.zero;
  bool _scrolled = false;
  bool _pushing = false;
  bool _hitEnd = false; // this gesture reached the list's end
  bool _closing = false;

  void _drag(double dy) => a.value = (a.value + dy / _h).clamp(0.0, 1.0);

  /// Finger lifted after pulling the panel down from the bar.
  void _release(double v) {
    if (v > 300 || (v >= -300 && a.value > 0.3)) {
      HapticFeedback.lightImpact();
      springTo(a, 1, velocity: v / _h);
    } else {
      _close();
    }
  }

  void _settle(double v) => (v < -300 || (v <= 300 && a.value < 0.6)) ? _close() : springTo(a, 1, velocity: v / _h);

  @override
  void dispose() {
    a.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    _h = MediaQuery.sizeOf(context).height;
    final p = Store.cfg.value.pal;
    return Material(
      type: MaterialType.transparency,
      child: Stack(
        children: [
          Positioned.fill(
            child: GestureDetector(
              onTap: _close,
              child: FadeTransition(
                // opaque early, so the stock shade collapsing underneath never shows through
                opacity: CurvedAnimation(parent: a, curve: const Interval(0, 0.3)),
                child: ColoredBox(color: p.bg),
              ),
            ),
          ),
          Positioned.fill(
            child: SlideTransition(
              position: Tween(begin: const Offset(0, -1), end: Offset.zero).animate(a),
              // a quick upward swipe anywhere closes it, unless that swipe was
              // scrolling a list; pushing a list past its end closes it too
              child: NotificationListener<ScrollNotification>(
                onNotification: (n) {
                  if (n.metrics.axis != Axis.vertical) return false;
                  if (n is ScrollUpdateNotification && n.dragDetails != null) _scrolled = true;
                  // list already at its end: the finger takes the whole panel up with it
                  if (n is OverscrollNotification && n.dragDetails != null && n.overscroll > 0) {
                    _pushing = _hitEnd = true;
                    _drag(-n.overscroll);
                  }
                  if (n is ScrollEndNotification && _pushing) {
                    _pushing = false;
                    _settle(n.dragDetails?.primaryVelocity ?? 0);
                  }
                  return false;
                },
                child: Listener(
                  onPointerDown: (e) {
                    _y0 = e.position.dy;
                    _t0 = e.timeStamp;
                    _scrolled = _hitEnd = false;
                  },
                  onPointerUp: (e) {
                    final dy = e.position.dy - _y0;
                    final fast = (e.timeStamp - _t0).inMilliseconds < 450;
                    if ((!_scrolled || _hitEnd) && dy < -90 && fast) _close();
                    // never leave it resting half-way: whatever handled this
                    // gesture has had its frame to start a spring by then
                    WidgetsBinding.instance.addPostFrameCallback((_) {
                      if (mounted && !a.isAnimating && a.value > 0 && a.value < 1) _settle(0);
                    });
                  },
                  child: ControlCenter(key: key, onDrag: _drag, onDragEnd: _settle, onClose: _close),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
