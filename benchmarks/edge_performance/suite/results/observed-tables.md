# Device-observed benchmark event table

Generated from retained successful cases only. All memory values are raw bytes; decimal GB/s is distinct from binary MiB. `scope=primary` identifies one target observation; pipeline/auxiliary rows are never substituted for primary targets.

| Case | ID | Scope | Repeat | Stage | Elapsed ms | RSS bytes | Peak sampled RSS bytes | Available bytes |
|---|---|---|---:|---|---:|---:|---:|---:|
| L01-prepare | L01 | primary | 1 | audio_window_creation | 42.532616 | 94814208 | 94814208 | 3241353216 |
| L02-L10-moss-lifecycle | L02 | primary | 3 | model_load | 723.724846 | 632057856 | 632057856 | 2655793152 |
| L02-L10-moss-lifecycle | L10 | primary | 3 | model_unload | 86.373 | 93859840 | 632057856 | 3193884672 |
| L03-moss-05 | L02 | auxiliary | 1 | model_load | 670.556308 | 631967744 | 631967744 | 2660007936 |
| L03-moss-05 | L03 | primary | 1 | transcription | 73547.150774 | 816689152 | 890638336 | 2506735616 |
| L03-moss-05 | L10 | auxiliary | 1 | model_unload | 105.273231 | 103374848 | 890638336 | 3220439040 |
| L04-moss-10 | L02 | auxiliary | 1 | model_load | 684.059077 | 631926784 | 631926784 | 2714796032 |
| L04-moss-10 | L04 | primary | 1 | transcription | 95622.924852 | 818675712 | 923955200 | 2483650560 |
| L04-moss-10 | L10 | auxiliary | 1 | model_unload | 114.225307 | 105345024 | 923955200 | 3196952576 |
| L05-moss-20 | L02 | auxiliary | 2 | model_load | 910.429462 | 632123392 | 632123392 | 2702540800 |
| L05-moss-20 | L05 | primary | 2 | transcription | 159181.815625 | 797278208 | 955588608 | 2515218432 |
| L05-moss-20 | L10 | auxiliary | 2 | model_unload | 100.547385 | 84082688 | 955588608 | 3228319744 |
| L06-moss-25 | L02 | auxiliary | 1 | model_load | 862.357231 | 630222848 | 630222848 | 2700251136 |
| L06-moss-25 | L06 | primary | 1 | transcription | 202223.147089 | 809099264 | 991105024 | 2525888512 |
| L06-moss-25 | L10 | auxiliary | 1 | model_unload | 114.603461 | 95772672 | 991105024 | 3239063552 |
| L07-moss-30 | L02 | auxiliary | 1 | model_load | 697.485 | 630919168 | 630919168 | 2705371136 |
| L07-moss-30 | L07 | primary | 1 | transcription | 232553.024245 | 810082304 | 1004023808 | 2531778560 |
| L07-moss-30 | L10 | auxiliary | 1 | model_unload | 117.284 | 97013760 | 1004023808 | 3244535808 |
| L08-moss-30-threads-2 | L02 | auxiliary | 1 | model_load | 667.341923 | 630964224 | 630964224 | 2716270592 |
| L08-moss-30-threads-2 | L08 | primary | 1 | transcription | 234052.907091 | 810127360 | 1004126208 | 2508009472 |
| L08-moss-30-threads-2 | L10 | auxiliary | 1 | model_unload | 118.307307 | 96829440 | 1004126208 | 3221110784 |
| L09-moss-15 | L02 | auxiliary | 1 | model_load | 708.13077 | 632303616 | 632303616 | 2670530560 |
| L09-moss-15 | L09 | primary | 1 | transcription | 115450.711084 | 819154944 | 943751168 | 2485288960 |
| L09-moss-15 | L10 | auxiliary | 1 | model_unload | 115.399693 | 105820160 | 943751168 | 3198590976 |
| L11-L15-qwen | L11 | primary | 1 | model_load | 4291.032385 | 1427963904 | 1427963904 | 3149864960 |
| L11-L15-qwen | L12 | primary | 1 | notes_and_deadline_extraction | 170295.38678 | 1435197440 | 1547472896 | 3250876416 |
| L11-L15-qwen | L13 | primary | 1 | deadline_extraction_shared_with_L12 | 170296.729549 | 1435197440 | 1547472896 | 3250876416 |
| L11-L15-qwen | L14 | primary | 1 | email_generation | 103893.034237 | 1425108992 | 1547472896 | 3237076992 |
| L11-L15-qwen | L15 | primary | 1 | model_unload | 264.216923 | 95670272 | 1547472896 | 3299094528 |
| L16-M08-sequential | L01 | auxiliary | 1 | audio_window_creation | 24.880615 | 95289344 | 95289344 | 3319857152 |
| L16-M08-sequential | L16 | primary | 1 | complete_30_second_audio | 400271.421255 | 74076160 | 1516691456 | 3260796928 |
| L16-M08-sequential | M08 | primary | 1 | sequentially_completed_pipeline_1 | 0.388616 | 74076160 | 1516691456 | 3260796928 |
| L16-M08-sequential | L01 | auxiliary | 2 | audio_window_creation | 57.698231 | 74301440 | 74301440 | 3260928000 |
| L16-M08-sequential | L16 | primary | 2 | complete_30_second_audio | 406971.983102 | 45314048 | 1492905984 | 3150671872 |
| L16-M08-sequential | M08 | primary | 2 | sequentially_completed_pipeline_2 | 0.383077 | 45314048 | 1492905984 | 3150671872 |
| L16-M08-sequential | L01 | auxiliary | 3 | audio_window_creation | 6.096692 | 45314048 | 45314048 | 3150671872 |
| L16-M08-sequential | L16 | primary | 3 | complete_30_second_audio | 410476.843333 | 40132608 | 1464086528 | 3233411072 |
| L16-M08-sequential | M08 | primary | 3 | sequentially_completed_pipeline_3 | 0.384 | 40132608 | 1464086528 | 3233411072 |
| M01-M07-inference | M01 | primary | 2 | baseline | 0.677846 | 91705344 | 91705344 | 3315740672 |
| M01-M07-inference | M02 | primary | 2 | moss_loaded | 741.554077 | 631025664 | 631025664 | 2775130112 |
| M01-M07-inference | M03 | primary | 2 | moss_inference | 227189.793245 | 810053632 | 1003991040 | 2589962240 |
| M01-M07-inference | M04 | primary | 2 | moss_unloaded | 111.201615 | 96768000 | 1003991040 | 3303374848 |
| M01-M07-inference | M05 | primary | 2 | qwen_loaded | 3507.693539 | 1431318528 | 1431318528 | 3239485440 |
| M01-M07-inference | M06 | primary | 2 | qwen_inference | 168106.898394 | 1428721664 | 1542664192 | 3229843456 |
| M01-M07-inference | M07 | primary | 2 | qwen_unloaded | 286.700616 | 99299328 | 1542664192 | 3291365376 |

## Bandwidth iterations

| Operation | Iteration | GB/s | Counted bytes |
|---|---:|---:|---:|
| sequential_read | 1 | 9.631859 | 134217728 |
| sequential_read | 2 | 9.70855 | 134217728 |
| sequential_read | 3 | 9.745424 | 134217728 |
| sequential_fill | 1 | 12.355056 | 134217728 |
| sequential_fill | 2 | 12.39059 | 134217728 |
| sequential_fill | 3 | 12.367668 | 134217728 |
| sequential_copy_read_plus_write | 1 | 11.080083 | 268435456 |
| sequential_copy_read_plus_write | 2 | 11.142526 | 268435456 |
| sequential_copy_read_plus_write | 3 | 11.156811 | 268435456 |
