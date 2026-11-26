#include <stdio.h>
#include <sys/utsname.h>
int main(void) { struct utsname info; if(uname(&info)) return 1; puts(info.machine); return 0; }
