/*
 * Copyright 2014-2025 Real Logic Limited.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.agrona.concurrent;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DynamicCompositeAgentTest
{
    private static final String ROLE_NAME = "roleName";

    @Test
    void shouldNotAllowAddAfterClose()
    {
        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);

        invoker.close();

        assertThrows(IllegalStateException.class, () -> compositeAgent.tryAdd(mock(Agent.class)));
    }

    @Test
    void shouldNotAllowRemoveAfterClose()
    {
        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);

        invoker.close();

        assertThrows(IllegalStateException.class, () -> compositeAgent.tryRemove(mock(Agent.class)));
    }

    @Test
    void shouldAddAgent() throws Exception
    {
        final Agent mockAgentOne = mock(Agent.class);

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, mockAgentOne);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);

        assertThat(compositeAgent.roleName(), is(ROLE_NAME));
        invoker.start();
        verify(mockAgentOne, times(1)).onStart();

        invoker.invoke();
        verify(mockAgentOne, times(1)).onStart();
        verify(mockAgentOne, times(1)).doWork();

        final Agent mockAgentTwo = mock(Agent.class);
        assertTrue(compositeAgent.tryAdd(mockAgentTwo));
        assertFalse(compositeAgent.hasAddAgentCompleted());

        invoker.invoke();
        assertTrue(compositeAgent.hasAddAgentCompleted());
        verify(mockAgentOne, times(1)).onStart();
        verify(mockAgentOne, times(2)).doWork();
        verify(mockAgentTwo, times(1)).onStart();
        verify(mockAgentTwo, times(1)).doWork();
    }

    @Test
    void shouldRemoveAgent() throws Exception
    {
        final Agent mockAgentOne = mock(Agent.class);
        final Agent mockAgentTwo = mock(Agent.class);

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, mockAgentOne, mockAgentTwo);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);
        invoker.start();
        verify(mockAgentOne, times(1)).onStart();
        verify(mockAgentTwo, times(1)).onStart();

        invoker.invoke();
        verify(mockAgentOne, times(1)).doWork();
        verify(mockAgentTwo, times(1)).doWork();

        assertTrue(compositeAgent.tryRemove(mockAgentTwo));
        assertFalse(compositeAgent.hasRemoveAgentCompleted());

        invoker.invoke();
        assertTrue(compositeAgent.hasRemoveAgentCompleted());
        verify(mockAgentOne, times(2)).doWork();
        verify(mockAgentTwo, times(1)).doWork();
        verify(mockAgentOne, times(1)).onStart();
        verify(mockAgentTwo, times(1)).onStart();
        verify(mockAgentTwo, times(1)).onClose();
    }

    @Test
    void shouldCloseAgents() throws Exception
    {
        final Agent mockAgentOne = mock(Agent.class);
        final Agent mockAgentTwo = mock(Agent.class);

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, mockAgentOne, mockAgentTwo);

        compositeAgent.onClose();
        verify(mockAgentOne, never()).doWork();
        verify(mockAgentTwo, never()).doWork();
        verify(mockAgentOne, never()).onStart();
        verify(mockAgentTwo, never()).onStart();
        verify(mockAgentOne, times(1)).onClose();
        verify(mockAgentTwo, times(1)).onClose();

        assertEquals(DynamicCompositeAgent.Status.CLOSED, compositeAgent.status());
    }

    @Test
    void shouldDetectConcurrentAdd()
    {
        final Agent mockAgentOne = mock(Agent.class);
        final Agent mockAgentTwo = mock(Agent.class);

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, mockAgentOne, mockAgentTwo);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);
        invoker.start();

        assertTrue(compositeAgent.tryAdd(mockAgentOne));
        assertFalse(compositeAgent.tryAdd(mockAgentTwo));

        invoker.invoke();
        assertTrue(compositeAgent.tryAdd(mockAgentTwo));
    }

    @Test
    void shouldDetectConcurrentRemove()
    {
        final Agent mockAgentOne = mock(Agent.class);
        final Agent mockAgentTwo = mock(Agent.class);

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, mockAgentOne, mockAgentTwo);
        final AgentInvoker invoker = new AgentInvoker(Throwable::printStackTrace, null, compositeAgent);
        invoker.start();

        assertTrue(compositeAgent.tryAdd(mockAgentOne));
        invoker.invoke();
        assertTrue(compositeAgent.tryAdd(mockAgentTwo));
        invoker.invoke();

        assertTrue(compositeAgent.tryRemove(mockAgentOne));
        assertFalse(compositeAgent.tryRemove(mockAgentTwo));
        invoker.invoke();

        assertTrue(compositeAgent.tryRemove(mockAgentTwo));
    }

    @Test
    void hasAddAgentCompletedShouldOnlyReturnTrueAfterOnStartCompletes() throws Exception
    {
        final AtomicBoolean started = new AtomicBoolean(false);
        final Agent dynamicAgent = new Agent()
        {
            @Override
            public void onStart()
            {
                started.set(true);
            }

            @Override
            public int doWork()
            {
                return 0;
            }

            @Override
            public String roleName()
            {
                return "dynamic-add";
            }
        };

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME);
        compositeAgent.onStart();
        assertTrue(compositeAgent.tryAdd(dynamicAgent));

        final CountDownLatch start = new CountDownLatch(1);
        final Thread dutyCycle = new Thread(() ->
        {
            try
            {
                start.await();
                compositeAgent.doWork();
            }
            catch (final Exception ex)
            {
                throw new RuntimeException(ex);
            }
        });
        dutyCycle.start();

        start.countDown();
        while (!compositeAgent.hasAddAgentCompleted())
        {
            Thread.yield();
        }

        final boolean observedStarted = started.get();
        dutyCycle.join();

        assertTrue(observedStarted, "hasAddAgentCompleted() returned true before agent.onStart() finished");
    }

    @Test
    void hasRemoveAgentCompletedShouldOnlyReturnTrueAfterOnCloseCompletes() throws Exception
    {
        final AtomicBoolean closed = new AtomicBoolean(false);
        final Agent dynamicAgent = new Agent()
        {
            @Override
            public int doWork()
            {
                return 0;
            }

            @Override
            public void onClose()
            {
                closed.set(true);
            }

            @Override
            public String roleName()
            {
                return "dynamic-remove";
            }
        };

        final DynamicCompositeAgent compositeAgent = new DynamicCompositeAgent(ROLE_NAME, dynamicAgent);
        compositeAgent.onStart();
        assertTrue(compositeAgent.tryRemove(dynamicAgent));

        final CountDownLatch start = new CountDownLatch(1);
        final Thread dutyCycle = new Thread(() ->
        {
            try
            {
                start.await();
                compositeAgent.doWork();
            }
            catch (final Exception ex)
            {
                throw new RuntimeException(ex);
            }
        });
        dutyCycle.start();

        start.countDown();
        while (!compositeAgent.hasRemoveAgentCompleted())
        {
            Thread.yield();
        }

        final boolean observedClosed = closed.get();
        dutyCycle.join();

        assertTrue(observedClosed, "hasRemoveAgentCompleted() returned true before agent.onClose() finished");
    }
}
