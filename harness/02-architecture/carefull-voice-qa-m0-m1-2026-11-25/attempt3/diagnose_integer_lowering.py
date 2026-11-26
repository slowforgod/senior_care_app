"""Bounded differential probe; this derived graph is never a product model."""
from pathlib import Path
import json
import numpy as np
import onnx
from onnx import helper, TensorProto
import onnxruntime as ort

ROOT=Path(__file__).resolve().parents[4]
OUT=Path(__file__).resolve().parent
model=onnx.load(str(ROOT/'build/app-assets/rag/model_int8_pc.onnx'))
nodes=[]
for i,n in enumerate(model.graph.node):
    if n.op_type!='MatMulInteger':
        nodes.append(n)
        continue
    names=[]
    for j,input_name in enumerate(n.input):
        name=f'diagnostic_{i}_cast{j}'
        nodes.append(helper.make_node('Cast',[input_name],[name],to=TensorProto.FLOAT))
        names.append(name)
    a=f'diagnostic_{i}_a';b=f'diagnostic_{i}_b';mm=f'diagnostic_{i}_mm'
    nodes.extend([helper.make_node('Sub',[names[0],names[2]],[a]),
                  helper.make_node('Sub',[names[1],names[3]],[b]),
                  helper.make_node('MatMul',[a,b],[mm]),
                  helper.make_node('Cast',[mm],list(n.output),to=TensorProto.INT32)])
del model.graph.node[:]
model.graph.node.extend(nodes)
path=OUT/'diagnostic-float-integer.onnx'
onnx.save(model,str(path))
opt=ort.SessionOptions();opt.intra_op_num_threads=2;opt.inter_op_num_threads=1
session=ort.InferenceSession(str(path),opt,providers=['CPUExecutionProvider'])
golden=json.loads((ROOT/'build/app-assets/rag-golden.json').read_text())
archived = OUT/'simulator-results.json'
container=Path((OUT/'probe-data-path.txt').read_text().strip())
core=json.loads((archived if archived.exists() else container/'Documents/probe-results.json').read_text())
actual={i['key']:i for i in core['items'] if 'vector' in i}
rows=[]
for item in golden['items'][:5]:
    ids=np.array([item['token_ids']],dtype=np.int64)
    hidden=session.run(None,{'input_ids':ids,'attention_mask':np.ones_like(ids),'token_type_ids':np.zeros_like(ids)})[0]
    vec=hidden.mean(1)[0];vec/=np.linalg.norm(vec)
    key=item['set']+'/'+item['id']
    def cosine(other):
        other=np.array(other,dtype=np.float32)
        return float(vec@other/(np.linalg.norm(vec)*np.linalg.norm(other)))
    rows.append({'key':key,'float_integer_to_golden_cosine':cosine(item['query_vector']),
                 'float_integer_to_coreml_cosine':cosine(actual[key]['vector']) if key in actual else None})
report={'kind':'5-case differential diagnostic, not equivalence verification','cases':rows,
        'meaning':'Only MatMulInteger lowered to float matmul/cast; all dynamic quantization remains ONNX',
        'count':5,'skipped':0}
(OUT/'integer-lowering-diagnostic.json').write_text(json.dumps(report,indent=2))
print(json.dumps(report,indent=2))
