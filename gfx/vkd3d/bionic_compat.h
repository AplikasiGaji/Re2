/* Force-included in vkd3d-proton C files: what bionic (API 29) lacks. */
#pragma once
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/syscall.h>
#include <unistd.h>
#define program_invocation_name ((char *)getprogname())
static inline int w64_renameat2(int od, const char *o, int nd, const char *n, unsigned int f)
{
    return (int)syscall(__NR_renameat2, od, o, nd, n, f);
}
#define renameat2 w64_renameat2
