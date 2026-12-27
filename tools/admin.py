#!/usr/bin/env python3
"""Defines PureFlow users from a computer, mainly the first one. Owners normally do this in the app.

Run it against a clone of the private data repository, then commit and push that clone:

    python3 tools/admin.py --data ../pureflow-data init
    python3 tools/admin.py --data ../pureflow-data add-technician "Kiran" --phone 9847000000
    python3 tools/admin.py --data ../pureflow-data add-user kiran "Kiran" technician --technician Kiran
    python3 tools/admin.py --data ../pureflow-data reset-password kiran
    python3 tools/admin.py --data ../pureflow-data deactivate kiran
    python3 tools/admin.py --data ../pureflow-data list

Deactivating stops the app from opening. Also delete that person's GitHub key to cut off the phone itself.
"""
import argparse
import json
import re
import secrets
import sys
from datetime import datetime, timezone
from pathlib import Path

ROLES = {"owner": "OWNER", "accountant": "OFFICE", "technician": "TECHNICIAN"}


def new_id():
    return datetime.now(timezone.utc).strftime("%Y%m%d%H%M%S-") + secrets.token_hex(3)


def write(path, record):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(record, indent=4, ensure_ascii=False) + "\n", encoding="utf-8")


def read_all(folder):
    return [json.loads(p.read_text(encoding="utf-8")) for p in sorted(folder.glob("*.json"))]


def find_technician(data, name):
    found = [t for t in read_all(data / "data/technicians") if t["name"].lower() == name.strip().lower()]
    return found[0] if found else None


def add_technician(data, name, phone=""):
    if find_technician(data, name):
        sys.exit(f'Technician "{name}" already exists')
    record = {"id": new_id(), "name": name.strip(), "phone": phone, "details": "", "active": True}
    write(data / f"data/technicians/{record['id']}.json", record)
    return record


def load_user(data, username):
    path = data / f"users/{username}.json"
    if not path.exists():
        sys.exit(f'There is no user "{username}"')
    return path, json.loads(path.read_text(encoding="utf-8"))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--data", required=True, type=Path, help="clone of the private data repository")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("init", help="create the starting files in an empty data repository")
    commands.add_parser("list", help="show every user")
    p = commands.add_parser("add-technician")
    p.add_argument("name")
    p.add_argument("--phone", default="")
    p = commands.add_parser("add-user")
    p.add_argument("username")
    p.add_argument("name")
    p.add_argument("role", choices=ROLES)
    p.add_argument("--technician", help="name in the technician list; required for technicians")
    commands.add_parser("make-admin").add_argument("username")
    p = commands.add_parser("set-role")
    p.add_argument("username")
    p.add_argument("role", choices=ROLES)
    p.add_argument("--technician")
    for name in ("reset-password", "deactivate", "activate"):
        commands.add_parser(name).add_argument("username")
    a = parser.parse_args()
    data = a.data
    if not (data / ".git").exists():
        sys.exit(f"{data} is not a clone of the data repository")

    def technician_id(role, name):
        if role != "technician" and not name:
            return None
        found = find_technician(data, name) if name else None
        if not found:
            sys.exit("Name an existing technician with --technician")
        return found["id"]

    if a.command == "init":
        if (data / "data/counters.json").exists():
            sys.exit("This data repository is already set up")
        write(data / "data/counters.json", {"lastInvoice": 0})
        for name in ("Service", "Replacement"):
            key = new_id()
            write(data / f"data/work-types/{key}.json", {"id": key, "name": name})
    elif a.command == "list":
        for u in read_all(data / "users"):
            state = "" if u["active"] else ", not active"
            password = "" if u.get("password") else ", has not chosen a password"
            print(f"{u['username']}: {u['name']}, {u['role'].lower()}{state}{password}")
    elif a.command == "add-technician":
        add_technician(data, a.name, a.phone)
    elif a.command == "add-user":
        if not re.fullmatch(r"[a-z0-9][a-z0-9._-]{1,30}", a.username):
            sys.exit("Use 2 to 31 small letters, digits, dots or dashes for the username")
        if (data / f"users/{a.username}.json").exists():
            sys.exit(f'User "{a.username}" already exists')
        write(data / f"users/{a.username}.json", {
            "username": a.username, "name": a.name.strip(), "role": ROLES[a.role], "active": True,
            "technicianId": technician_id(a.role, a.technician), "password": None,
        })
    else:
        path, user = load_user(data, a.username)
        if a.command == "make-admin":
            user["role"], user["admin"] = "OWNER", True
        elif a.command == "set-role":
            user["role"] = ROLES[a.role]
            user["technicianId"] = technician_id(a.role, a.technician)
        elif a.command == "reset-password":
            user["password"] = None
        else:
            user["active"] = a.command == "activate"
        write(path, user)
    if a.command != "list":
        print(f"Done. Now commit and push {data}")


if __name__ == "__main__":
    main()
