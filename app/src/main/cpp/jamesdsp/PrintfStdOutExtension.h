/* Replacement header written by MicMask (GPL-3.0): in JDSP4Linux, jdspController.c includes PrintfStdOutExtension.h to redirect printf / Android logs to the desktop side;
 * on Android the NDK's liblog is used directly, so only <android/log.h> is included here. */
#ifndef MICMASK_PRINTF_STDOUT_EXTENSION_H
#define MICMASK_PRINTF_STDOUT_EXTENSION_H
#include <android/log.h>
#endif
