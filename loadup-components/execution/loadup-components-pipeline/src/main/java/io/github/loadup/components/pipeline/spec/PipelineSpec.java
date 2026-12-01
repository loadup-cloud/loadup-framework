/*
 * Copyright (C) 2025-2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.loadup.components.pipeline.spec;

import io.github.loadup.components.pipeline.api.IStage;
import io.github.loadup.components.pipeline.stage.function.InnerBizProcessConsumerStage;
import io.github.loadup.components.pipeline.stage.function.InnerDataPrepareFunctionStage;
import io.github.loadup.components.pipeline.stage.function.InnerDataProcessBiConsumerStage;
import io.github.loadup.components.pipeline.stage.function.InnerParamVerifyConsumerStage;
import io.github.loadup.components.pipeline.stage.function.InnerResultAssembleFunctionStage;
import io.github.loadup.components.pipeline.tx.EndTxMarker;
import io.github.loadup.components.pipeline.tx.ITxInitializer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

@SuppressWarnings("rawtypes")
public final class PipelineSpec {

    /** Ordered list of stage classes (Spring beans or inner lambda-stage markers). */
    private final List<Class<? extends IStage>> stageList;

    private final Map<Integer, Integer> transactionEnds;

    /**
     * Index → Consumer mapping for stages that are {@link InnerParamVerifyConsumerStage} or {@link
     * InnerBizProcessConsumerStage}.
     */
    private final Map<Integer, Consumer> consumerIndexMap;

    /**
     * Index → Function mapping for stages that are {@link InnerDataPrepareFunctionStage} or {@link
     * InnerResultAssembleFunctionStage}.
     */
    private final Map<Integer, Function> functionIndexMap;

    /** Index → BiConsumer mapping for stages that are {@link InnerDataProcessBiConsumerStage}. */
    private final Map<Integer, BiConsumer> biConsumerIndexMap;

    public PipelineSpec(
            List<Class<? extends IStage>> stageList,
            Map<Integer, Consumer> consumerIndexMap,
            Map<Integer, Function> functionIndexMap,
            Map<Integer, BiConsumer> biConsumerIndexMap) {
        this.stageList = new ArrayList<>(stageList);
        this.transactionEnds = findTransactionEnds(this.stageList);
        this.consumerIndexMap = new HashMap<>(consumerIndexMap);
        this.functionIndexMap = new HashMap<>(functionIndexMap);
        this.biConsumerIndexMap = new HashMap<>(biConsumerIndexMap);
    }

    private static Map<Integer, Integer> findTransactionEnds(List<Class<? extends IStage>> stages) {
        var starts = new ArrayDeque<Integer>();
        var ends = new HashMap<Integer, Integer>();
        for (int index = 0; index < stages.size(); index++) {
            Class<? extends IStage> stage = stages.get(index);
            if (ITxInitializer.class.isAssignableFrom(stage)) {
                starts.push(index);
            } else if (stage == EndTxMarker.class) {
                if (starts.isEmpty()) {
                    throw new IllegalArgumentException("Pipeline endTx has no matching startTx");
                }
                ends.put(starts.pop(), index);
            }
        }
        if (starts.size() > 1) {
            throw new IllegalArgumentException("Nested pipeline transactions require endTx");
        }
        if (!starts.isEmpty()) {
            ends.put(starts.pop(), stages.size());
        }
        return Map.copyOf(ends);
    }

    public int transactionEnd(int start) {
        return transactionEnds.get(start);
    }

    public List<Class<? extends IStage>> getStageList() {
        return Collections.unmodifiableList(stageList);
    }

    public Map<Integer, Consumer> getConsumerIndexMap() {
        return Collections.unmodifiableMap(consumerIndexMap);
    }

    public Map<Integer, Function> getFunctionIndexMap() {
        return Collections.unmodifiableMap(functionIndexMap);
    }

    public Map<Integer, BiConsumer> getBiConsumerIndexMap() {
        return Collections.unmodifiableMap(biConsumerIndexMap);
    }
}
