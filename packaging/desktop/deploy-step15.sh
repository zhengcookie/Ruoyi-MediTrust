set -u
J=/opt/meditrust/app/ruoyi-admin.jar
ST=$(mktemp -d); mkdir -p $ST/BOOT-INF/classes/static
echo '<!doctype html><title>probe</title>' > $ST/BOOT-INF/classes/static/probe.html
cd $ST
echo "--- zip version ---"; zip -v | head -2
echo "--- attempt ---"
zip -r -X "$J" BOOT-INF/classes/static; echo "zip exit=$?"
echo "--- verify probe ---"
unzip -l "$J" | grep -E 'probe.html|static/' | head -5