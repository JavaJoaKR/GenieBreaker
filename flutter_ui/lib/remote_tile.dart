import 'package:flutter/material.dart';
import 'tv_focus.dart';
import 'tv_theme.dart';

class RemoteTile extends StatefulWidget {
  final String title;
  final String? subtitle;
  final IconData icon;
  final Widget? leading;
  final FocusNode? focusNode;
  final bool autofocus;
  final bool selected;
  final bool navigation;
  final int maxLabelLines;
  final bool? toggle;
  final bool danger;
  final Color? accent;
  final VoidCallback? onFocus;
  final VoidCallback onTap;
  const RemoteTile(
    this.title, {
    super.key,
    this.subtitle,
    this.icon = Icons.chevron_right_rounded,
    this.leading,
    this.focusNode,
    this.autofocus = false,
    this.selected = false,
    this.navigation = false,
    this.maxLabelLines = 2,
    this.toggle,
    this.danger = false,
    this.accent,
    this.onFocus,
    required this.onTap,
  });
  @override
  State<RemoteTile> createState() => _RemoteTileState();
}

class _RemoteTileState extends State<RemoteTile> {
  bool focused = false;
  @override
  Widget build(BuildContext context) => Padding(
    padding: EdgeInsets.only(bottom: widget.navigation ? 2 : 6),
    child: FocusableActionDetector(
      focusNode: widget.focusNode,
      autofocus: widget.autofocus,
      onFocusChange: (value) {
        if (mounted) setState(() => focused = value);
        if (value) {
          widget.onFocus?.call();
          Scrollable.ensureVisible(context, alignment: .5, duration: Duration.zero);
        }
      },
      shortcuts: tvActivationShortcuts,
      actions: {
        ActivateIntent: CallbackAction<ActivateIntent>(
          onInvoke: (_) {
            widget.onTap();
            return null;
          },
        ),
      },
      child: Semantics(
        button: true,
        selected: widget.selected,
        toggled: widget.toggle,
        child: GestureDetector(
          onTap: widget.onTap,
          child: Container(
            constraints: BoxConstraints(minHeight: widget.navigation ? 42 : 50),
            padding: EdgeInsets.symmetric(horizontal: widget.navigation ? 8 : 12, vertical: 6),
            decoration: BoxDecoration(
              color: focused
                  ? focusPaper
                  : widget.selected
                  ? selectedFill
                  : widget.navigation
                  ? Colors.transparent
                  : raised,
              borderRadius: BorderRadius.circular(tileRadius),
              border: widget.navigation
                  ? null
                  : Border.all(color: focused ? ink : divider),
            ),
            child: Row(
              children: [
                if (widget.accent != null) ...[
                  Icon(widget.icon, size: 24, color: focused ? paperInk : widget.accent),
                  const SizedBox(width: 8),
                ] else if (widget.navigation) ...[
                  Icon(widget.icon, size: 21, color: focused ? paperInk : widget.selected ? ink : muted),
                  const SizedBox(width: 8),
                ] else if (widget.toggle == null) ...[
                  Container(
                    width: 30,
                    height: 30,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: focused ? const Color(0xffd5d5d5) : selectedFill,
                      borderRadius: BorderRadius.circular(4.5),
                    ),
                    child:
                        widget.leading ??
                        Icon(
                          widget.icon,
                          color: focused ? paperInk : widget.danger ? ink : accentTone,
                          size: 20,
                        ),
                  ),
                  const SizedBox(width: 8),
                ],
                Expanded(
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        widget.title,
                        maxLines: widget.maxLabelLines,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: widget.navigation ? 15 : 17,
                          height: 1.25,
                          fontWeight: FontWeight.w500,
                          color: focused ? paperInk : widget.accent ?? ink,
                        ),
                      ),
                      if (widget.subtitle?.isNotEmpty == true) ...[
                        const SizedBox(height: 2),
                        Text(
                          widget.subtitle!,
                          maxLines: widget.maxLabelLines,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(color: focused ? paperInk : muted, fontSize: 13, height: 1.35),
                        ),
                      ],
                    ],
                  ),
                ),
                if (widget.selected && !widget.navigation && widget.toggle == null) ...[
                  const SizedBox(width: 6),
                  Icon(Icons.check_rounded, size: 17, color: focused ? paperInk : accentTone),
                ],
                if (widget.toggle != null) ...[
                  const SizedBox(width: 16),
                  Icon(
                    widget.toggle! ? Icons.toggle_on_rounded : Icons.toggle_off_outlined,
                    size: 36,
                    color: focused ? paperInk : widget.toggle! ? accentTone : muted,
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    ),
  );
}
