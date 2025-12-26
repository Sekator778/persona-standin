# Security Policy

## Reporting a vulnerability

Please do not open a public issue for security reports.

Send details to the maintainers via GitHub Security Advisories or a private message.
Include:

- A clear description of the issue
- Steps to reproduce
- Impact assessment
- Any suggested mitigations

We will acknowledge receipt and work on a fix as quickly as possible.

## Threat model (brief)

This project runs as a logged-in Telegram user account and processes chat content.
Risk areas include message data exposure, leaked session files, or credential misuse.

The highest-impact failures are unauthorized access to the Telegram session or
database credentials. Always store secrets in environment variables or a secrets
manager and avoid committing TDLib/Telethon session files.
