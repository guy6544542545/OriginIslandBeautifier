#!/data/data/com.termux/files/usr/bin/bash
set -e

REPO_DIR="$HOME/OriginIslandBeautifier"
APK_OUT="$HOME/OriginIslandBeautifier-latest.apk"
cd "$REPO_DIR"

if [ -n "$(git status --porcelain)" ]; then
  echo "1) Отправляем изменения в GitHub..."
  git add -A
  git commit -m "Update OriginIslandBeautifier $(date '+%Y-%m-%d %H:%M')"
  git push
fi

echo "2) Ждём завершения сборки в GitHub Actions..."
sleep 2
RUN_ID=$(gh run list --limit 1 --json databaseId --jq '.[0].databaseId')
echo "Run ID: $RUN_ID"

while true; do
  STATUS=$(gh run view "$RUN_ID" --json status,conclusion --jq '.status + ":" + (.conclusion // "")' 2>/dev/null || echo "retry:")
  STATE="${STATUS%%:*}"
  CONCL="${STATUS#*:}"
  if [ "$STATE" = "completed" ]; then
    echo "Статус сборки: $CONCL"
    if [ "$CONCL" != "success" ]; then
      echo "=== Ошибка сборки! Лог: ==="
      gh run view "$RUN_ID" --log-failed || true
      exit 1
    fi
    break
  fi
  echo "  сборка ещё идёт ($STATE)..."
  sleep 8
done

echo "3) Скачиваем собранный APK..."
rm -f "$APK_OUT"
gh release download latest -p "*.apk" -O "$APK_OUT" --clobber || {
  TMP_DL="$HOME/.island_dl"
  rm -rf "$TMP_DL" && mkdir -p "$TMP_DL"
  gh run download "$RUN_ID" -n OriginIslandBeautifier-release -D "$TMP_DL"
  cp "$TMP_DL"/*.apk "$APK_OUT"
  rm -rf "$TMP_DL"
}

echo "4) Устанавливаем APK через root..."
su -c "pm install -r -t '$APK_OUT'" || su -c "cp '$APK_OUT' /data/local/tmp/oib.apk && pm install -r -t /data/local/tmp/oib.apk && rm -f /data/local/tmp/oib.apk"

echo "5) Перезапускаем SystemUI..."
su -c "pkill -f com.vivo.systemuiplugin; pkill -f com.android.systemui; pkill -f com.vivo.musicwidgetmix" || true
echo "Готово! Проверь островок и приложение Origin Island Beautifier."
