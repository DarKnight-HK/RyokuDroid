import 'package:flutter/material.dart';

import 'control.dart';
import 'native.dart';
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
    Native.on('ccOpen', _open);
    Native.on('ccClose', _close);
  }

  Future<void> _open() async {
    await Store.load(); // palette may have changed since this engine started
    a.value = 0;
    a.animateTo(1, curve: Curves.easeOutCubic);
    key.currentState?.open();
  }

  Future<void> _close() async {
    if (a.status == AnimationStatus.reverse) return;
    await a.animateBack(0, curve: Curves.easeInCubic);
    key.currentState?.close();
    Native.ccDone();
  }

  double _y0 = 0;
  Duration _t0 = Duration.zero;
  bool _scrolled = false;

  void _drag(double dy) => a.value = (a.value + dy / _h).clamp(0.0, 1.0);

  void _settle(double v) => (v < -300 || (v <= 300 && a.value < 0.6)) ? _close() : a.animateTo(1);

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
                opacity: a,
                child: ColoredBox(color: p.bg.withValues(alpha: 0.975)),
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
                  if (n is ScrollUpdateNotification && n.dragDetails != null) _scrolled = true;
                  if (n is OverscrollNotification && n.dragDetails != null && n.overscroll > 24) _close();
                  return false;
                },
                child: Listener(
                  onPointerDown: (e) {
                    _y0 = e.position.dy;
                    _t0 = e.timeStamp;
                    _scrolled = false;
                  },
                  onPointerUp: (e) {
                    final dy = e.position.dy - _y0;
                    final fast = (e.timeStamp - _t0).inMilliseconds < 450;
                    if (!_scrolled && dy < -90 && fast) _close();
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
