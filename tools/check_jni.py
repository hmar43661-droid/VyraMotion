#!/usr/bin/env python3
"""
Checks that every Kotlin `external fun` has a matching C++ JNI function, and the other way round.

Why this exists: if a Kotlin native method and its C++ partner disagree (different name, argument
types or return type), the app builds fine and then crashes with "UnsatisfiedLinkError" the first
time the method is called. This script finds such mistakes before the app is built.

Run from the project root:   python3 tools/check_jni.py
Exit code 0 = everything matches, 1 = problems found.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KOTLIN_DIR = ROOT / "app" / "src" / "main" / "java"
CPP_FILE = ROOT / "app" / "src" / "main" / "cpp" / "jni" / "jni_bridge.cpp"

KOTLIN_TO_JNI = {
    "Long": "jlong", "Int": "jint", "Short": "jshort", "Byte": "jbyte",
    "Boolean": "jboolean", "Float": "jfloat", "Double": "jdouble",
    "String": "jstring", "Surface": "jobject", "ByteBuffer": "jobject", "Unit": "void",
    "LongArray": "jlongArray", "IntArray": "jintArray", "FloatArray": "jfloatArray",
    "ByteArray": "jbyteArray", "DoubleArray": "jdoubleArray",
}


def mangle(text):
    """JNI name mangling: '_' becomes '_1', '.' becomes '_'."""
    return text.replace("_", "_1").replace(".", "_")


def kotlin_externals():
    result = {}
    for path in sorted(KOTLIN_DIR.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        package = re.search(r"^package\s+([\w.]+)", text, re.M)
        if not package:
            continue
        class_marks = [(m.start(), m.group(1)) for m in re.finditer(r"^(?:class|object)\s+(\w+)", text, re.M)]
        for m in re.finditer(r"external\s+fun\s+(\w+)\s*\(([^)]*)\)\s*(?::\s*([\w.]+))?", text, re.S):
            owners = [name for pos, name in class_marks if pos < m.start()]
            if not owners:
                print(f"ERROR {path.name}: cannot find the class that owns `{m.group(1)}`")
                continue
            params = []
            for part in [p.strip() for p in m.group(2).split(",") if p.strip()]:
                kotlin_type = part.split(":", 1)[1].strip().rstrip("?")
                params.append(KOTLIN_TO_JNI.get(kotlin_type, "UNKNOWN(" + kotlin_type + ")"))
            ret = KOTLIN_TO_JNI.get(m.group(3) or "Unit", "UNKNOWN(" + str(m.group(3)) + ")")
            symbol = "Java_" + mangle(package.group(1)) + "_" + mangle(owners[-1]) + "_" + mangle(m.group(1))
            result[symbol] = (ret, params, path.name + ":" + m.group(1))
    return result


def cpp_functions():
    text = CPP_FILE.read_text(encoding="utf-8")
    result = {}
    for m in re.finditer(r"JNIEXPORT\s+(\w+)\s+JNICALL\s+(Java_\w+)\s*\(([^)]*)\)", text, re.S):
        raw = [p.strip() for p in m.group(3).split(",")]
        types = []
        for p in raw:
            tokens = p.replace("*", " * ").split()
            types.append(tokens[0] if tokens else "")
        # first two parameters are always (JNIEnv*, jobject/jclass)
        result[m.group(2)] = (m.group(1), types[2:], types[:2])
    return result


def main():
    kotlin = kotlin_externals()
    cpp = cpp_functions()
    problems = 0

    for symbol, (ret, params, where) in sorted(kotlin.items()):
        if symbol not in cpp:
            print(f"ERROR  Kotlin {where} has no C++ function named {symbol}")
            problems += 1
            continue
        c_ret, c_params, c_head = cpp[symbol]
        if c_head[0] != "JNIEnv":
            print(f"ERROR  {symbol}: first C++ parameter must be JNIEnv*, found {c_head[0]}")
            problems += 1
        # Kotlin passes a Long handle first for NativeEngine methods; it is part of `params` already.
        if c_params != params:
            print(f"ERROR  {symbol}: argument types differ\n         Kotlin: {params}\n         C++   : {c_params}")
            problems += 1
        if c_ret != ret:
            print(f"ERROR  {symbol}: return type differs (Kotlin {ret}, C++ {c_ret})")
            problems += 1

    for symbol in sorted(cpp):
        if symbol not in kotlin:
            print(f"ERROR  C++ function {symbol} has no Kotlin `external fun` partner")
            problems += 1

    if problems:
        print(f"\nJNI check FAILED: {problems} problem(s).")
        return 1
    print(f"JNI check passed: {len(kotlin)} Kotlin native methods match {len(cpp)} C++ functions.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
