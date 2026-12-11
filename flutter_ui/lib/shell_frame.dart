import 'package:flutter/material.dart';
import 'remote_tile.dart';
import 'tv_theme.dart';

enum TvTab {
  home('홈', Icons.home_rounded),
  bluetooth('블루투스', Icons.bluetooth_rounded),
  apps('앱 관리', Icons.apps_rounded),
  shortcuts('바로가기', Icons.open_in_new_rounded),
  files('파일 탐색기', Icons.folder_outlined),
  storage('저장 공간', Icons.storage_rounded),
  mapping('버튼 매핑', Icons.gamepad_outlined),
  settings('설정', Icons.settings_outlined);

  final String title;
  final IconData icon;
  const TvTab(this.title, this.icon);
}

class ShellFrame extends StatelessWidget {
  final TvTab tab;
  final String version;
  final String? contextLabel, error;
  final Widget child;
  final bool compact;
  final FocusScopeNode sidebarScope, contentScope;
  final FocusNode Function(String) node;
  final ValueChanged<String> onFocus, onSelect;
  const ShellFrame({
    super.key,
    required this.tab,
    required this.version,
    this.contextLabel,
    this.error,
    required this.child,
    required this.compact,
    required this.node,
    required this.sidebarScope,
    required this.contentScope,
    required this.onFocus,
    required this.onSelect,
  });

  static double gutter(bool compact) => compact ? 12 : 20;
  static double railWidth(bool compact) => compact ? 152 : 186;
  static double outerHorizontal(bool compact) => compact ? 18 : 24;
  static Widget versionLabel(String version) =>
      Text(
        'v$version',
        style: const TextStyle(color: muted, fontSize: 12, fontFeatures: [FontFeature.tabularFigures()]),
      );

  @override
  Widget build(BuildContext context) {
    final gap = gutter(compact);
    return ColoredBox(
      color: canvas,
      child: Padding(
        padding: EdgeInsets.symmetric(
          horizontal: outerHorizontal(compact),
          vertical: compact ? 14 : 18,
        ),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Container(
              width: railWidth(compact),
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 11),
              decoration: BoxDecoration(
                color: railSurface,
                borderRadius: BorderRadius.circular(railRadius),
                border: Border.all(color: divider),
              ),
              child: FocusScope(
                node: sidebarScope,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const Padding(
                      padding: EdgeInsets.fromLTRB(8, 4, 3, 11),
                      child: Text(
                        'GenieBreaker',
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(fontSize: 20, fontWeight: FontWeight.w800, letterSpacing: -.75),
                      ),
                    ),
                    const Divider(height: 1, color: divider),
                    const SizedBox(height: 8),
                    Expanded(
                      child: SingleChildScrollView(
                        child: Column(
                          children: [
                            for (final item in TvTab.values) ...[
                              if (item == TvTab.bluetooth)
                                const _RailSection('기기 관리'),
                              if (item == TvTab.files)
                                const _RailSection('도구'),
                              RemoteTile(
                                item.title,
                                key: ValueKey('nav:${item.name}'),
                                navigation: true,
                                focusNode: node('nav:${item.name}'),
                                selected: tab == item,
                                icon: item.icon,
                                onFocus: () => onFocus('nav:${item.name}'),
                                onTap: () => onSelect(item.name),
                              ),
                            ],
                          ],
                        ),
                      ),
                    ),
                    if (version.isNotEmpty)
                      Padding(
                        padding: const EdgeInsets.fromLTRB(8, 9, 0, 0),
                        child: versionLabel(version),
                      ),
                  ],
                ),
              ),
            ),
            SizedBox(width: gap),
            Expanded(
              child: FocusScope(
                node: contentScope,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Row(
                      children: [
                        ExcludeSemantics(
                          child: Container(
                            width: compact ? 38 : 45,
                            height: compact ? 38 : 45,
                            alignment: Alignment.center,
                            decoration: BoxDecoration(
                              color: railSurface,
                              borderRadius: BorderRadius.circular(insetRadius),
                              border: Border.all(color: divider),
                            ),
                            child: Icon(tab.icon, color: ink, size: compact ? 20 : 24),
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Semantics(
                            header: true,
                            child: Text(
                              tab.title,
                              style: TextStyle(
                                fontSize: compact ? 27 : 32,
                                height: 1.2,
                                letterSpacing: -.6,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                        ),
                        if (contextLabel != null) ...[
                          const SizedBox(width: 12),
                          Flexible(
                            child: Text(
                              contextLabel!,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              textAlign: TextAlign.end,
                              style: const TextStyle(
                                color: accentTone,
                                fontWeight: FontWeight.w600,
                                fontSize: 15,
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
                    const SizedBox(height: 10),
                    const Divider(height: 1, color: divider),
                    SizedBox(height: compact ? 7 : 10),
                    if (error != null)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 8),
                        child: Text(
                          error!,
                          maxLines: 3,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(color: ink, fontWeight: FontWeight.w600),
                        ),
                      ),
                    Expanded(child: child),
                  ],
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _RailSection extends StatelessWidget {
  final String title;
  const _RailSection(this.title);

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(8, 10, 8, 5),
    child: Align(
      alignment: AlignmentDirectional.centerStart,
      child: Semantics(
        header: true,
        child: Text(
          title,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: const TextStyle(
            color: muted,
            fontSize: 12,
            fontWeight: FontWeight.w600,
          ),
        ),
      ),
    ),
  );
}
