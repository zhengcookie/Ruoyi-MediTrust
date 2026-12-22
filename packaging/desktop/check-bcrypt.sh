#!/usr/bin/env bash
# check-bcrypt.sh — 用 jar 内自带的 spring-security-crypto 校验 admin123 是否匹配库里的哈希
set -uo pipefail
PREFIX="${MEDITRUST_PREFIX:-/opt/meditrust}"
JAR="${PREFIX}/app/ruoyi-admin.jar"
WORK=/tmp/bcryptcheck
rm -rf "${WORK}"; mkdir -p "${WORK}"; cd "${WORK}"
[[ -f "${PREFIX}/data/secrets/meditrust.env" ]] && . "${PREFIX}/data/secrets/meditrust.env"
HASH="$("${PREFIX}/runtime/mysql/mysql" --defaults-file="${PREFIX}/config/my.cnf" -S "${PREFIX}/data/run/mysqld.sock" \
        -uroot -p"${DB_PASSWORD:-}" meditrust -N -e "SELECT password FROM sys_user WHERE user_name='admin'" 2>/dev/null)"
echo "库里的哈希: ${HASH}"
unzip -o -q "${JAR}" 'BOOT-INF/lib/spring-security-crypto*.jar' -d "${WORK}"
JAR_CP="$(ls "${WORK}"/BOOT-INF/lib/spring-security-crypto*.jar | head -1)"
echo "crypto jar: ${JAR_CP}"

cat > Check.java <<'EOF'
import org.springframework.security.crypto.bcrypt.BCrypt;
public class Check {
    public static void main(String[] a) {
        String hash = a[0];
        for (String pw : new String[]{"admin123", "123456", "Admin123"}) {
            boolean ok;
            try { ok = BCrypt.checkpw(pw, hash); } catch (Exception e) { ok = false; }
            System.out.println(pw + " -> " + ok);
        }
        System.out.println("new hash for admin123: " + BCrypt.hashpw("admin123", BCrypt.gensalt(10)));
    }
}
EOF
"${PREFIX}/runtime/jre/bin/javac" -cp "${JAR_CP}" -d . Check.java 2>&1 | head -5
"${PREFIX}/runtime/jre/bin/java" -cp "${JAR_CP}:." Check "${HASH}" 2>&1 | head -10
