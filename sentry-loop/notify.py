"""sentry-loop 처리 결과를 Gmail SMTP로 메일 알림한다 — perf-loop의 notify.py와 같은 방식.

사용:
  python -I notify.py --status <완료|실패|중복|오류> --subject "<제목>" [--body-file report.md] [--body "<본문>"]
                      [--attach event.json ...] [--dry-run]

설정 (SENTRY_LOOP_HOME/.env 또는 환경변수):
  SENTRY_LOOP_SMTP_USER          보내는 Gmail 주소
  SENTRY_LOOP_SMTP_APP_PASSWORD  Google 계정의 "앱 비밀번호" 16자리
  SENTRY_LOOP_MAIL_TO            받는 주소 (쉼표로 여러 개)
  SENTRY_LOOP_SMTP_HOST / PORT   기본 smtp.gmail.com / 587 (STARTTLS)

perf-loop와 같은 Gmail 계정을 쓴다면 PERF_LOOP_SMTP_USER/APP_PASSWORD와 같은 값을
SENTRY_LOOP_HOME/.env에 그대로 복사해 넣으면 된다 — .env 파일 자체는 공유하지 않는다
(두 루프의 상태 폴더가 분리되어 있어야 겹쳐 돌 때 섞이지 않는다).

메일 설정이 비어 있으면 보내지 않고 종료 코드 2로 끝난다.
--dry-run이면 실제로 보내지 않고 만들어질 메일을 출력한다.
"""
import argparse
import mimetypes
import os
import re
import smtplib
import ssl
import sys
from email.message import EmailMessage
from pathlib import Path

HOME = Path(os.environ.get("SENTRY_LOOP_HOME", "C:/Users/dong3/mulTicket-sentry-loop"))
STATUS_TAG = {"완료": "✅", "실패": "⚠️", "중복": "⏭️", "오류": "❌"}


def load_env():
    env_file = HOME / ".env"
    if env_file.exists():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                v = re.sub(r"\s+#.*$", "", v)  # "값  # 설명" 형태의 줄 끝 인라인 주석 제거
                os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


def build(args, sender, recipients):
    msg = EmailMessage()
    tag = STATUS_TAG.get(args.status, "")
    msg["Subject"] = f"[mulTicket Sentry 루프] {tag} {args.status} — {args.subject}".strip()
    msg["From"] = sender
    msg["To"] = ", ".join(recipients)
    body = args.body or ""
    if args.body_file:
        body = (body + "\n\n" if body else "") + Path(args.body_file).read_text(encoding="utf-8")
    msg.set_content(body or "(본문 없음)")
    for path in args.attach or []:
        p = Path(path)
        if not p.is_file():
            continue
        ctype, _ = mimetypes.guess_type(p.name)
        maintype, subtype = (ctype or "application/octet-stream").split("/", 1)
        msg.add_attachment(p.read_bytes(), maintype=maintype, subtype=subtype, filename=p.name)
    return msg


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    load_env()
    ap = argparse.ArgumentParser()
    ap.add_argument("--status", required=True, choices=list(STATUS_TAG))
    ap.add_argument("--subject", required=True)
    ap.add_argument("--body")
    ap.add_argument("--body-file")
    ap.add_argument("--attach", nargs="*")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    user = os.environ.get("SENTRY_LOOP_SMTP_USER", "")
    password = os.environ.get("SENTRY_LOOP_SMTP_APP_PASSWORD", "").replace(" ", "")
    recipients = [a.strip() for a in os.environ.get("SENTRY_LOOP_MAIL_TO", "").split(",") if a.strip()]
    host = os.environ.get("SENTRY_LOOP_SMTP_HOST", "smtp.gmail.com")
    port = int(os.environ.get("SENTRY_LOOP_SMTP_PORT", "587"))

    msg = build(args, user or "(보내는 주소 미설정)", recipients or ["(받는 주소 미설정)"])
    if args.dry_run:
        print(msg.as_string()[:3000])
        return 0
    if not (user and password and recipients):
        print("메일 설정 없음(SENTRY_LOOP_SMTP_USER / SENTRY_LOOP_SMTP_APP_PASSWORD / SENTRY_LOOP_MAIL_TO) — 보내지 않음")
        return 2
    try:
        with smtplib.SMTP(host, port, timeout=20) as s:
            s.starttls(context=ssl.create_default_context())
            s.login(user, password)
            s.send_message(msg)
    except (smtplib.SMTPException, OSError) as e:
        print(f"메일 발송 실패: {e}")
        return 1
    print(f"메일 발송 완료 → {len(recipients)}명")
    return 0


if __name__ == "__main__":
    sys.exit(main())
