package com.wangzan101.mika.core.cap.sandbox

/**
 * The packages installed in the running environment can be roughly divided into several categories: Python and Node running environments (together with packaging tools such as pip and npm); packages for processing documents and images.
 *(Everything `apk:` needs in the skill script list is here, such as py3-pypdf for PDF extraction, poppler-utils, py3-pillow and Chinese fonts);
 *Common command line tools (curl, zip, git, jq, etc.); and tzdata required to follow the phone's time zone. The list is just the following, the comments will not be listed one by one.。
 * They are all in the main/community of Alpine 3.22, and the built-in running environment is loaded when building.
 *(WANT of tools/sandbox/build-runtime.py is consistent with this, check with BundledRuntimeTest)。
 */
val SANDBOX_PACKAGES: List<String> = listOf(
    "python3", "nodejs", "npm", "py3-pillow", "py3-pypdf", "tzdata",
    "py3-pip", "py3-setuptools", "py3-wheel", "py3-packaging",
    "poppler-utils", "font-wqy-zenhei", "fontconfig",
    "curl", "unzip", "zip", "git", "jq",
)
