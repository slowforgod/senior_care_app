#include "whisper.h"
int main(){struct whisper_context_params p = whisper_context_default_params(); return p.use_gpu ? 0 : 0;}
