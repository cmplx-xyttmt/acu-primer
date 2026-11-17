<script lang="ts">
  // A card's text: plain, with `inline code` and ``` fenced blocks (forgetting/CONTRACT.md).
  // Built from parts rather than HTML, so a card can never inject markup.
  let { text }: { text: string } = $props();

  type Part = { kind: "block"; text: string } | { kind: "para"; bits: { code: boolean; text: string }[] };

  const parts = $derived.by(() => {
    const out: Part[] = [];
    text.split(/```[a-z]*\n?/).forEach((chunk, i) => {
      if (i % 2 === 1) out.push({ kind: "block", text: chunk.replace(/\n$/, "") });
      else if (chunk.trim())
        out.push({ kind: "para", bits: chunk.trim().split("`").map((t, j) => ({ code: j % 2 === 1, text: t })) });
    });
    return out;
  });
</script>

{#each parts as part}
  {#if part.kind === "block"}
    <pre>{part.text}</pre>
  {:else}
    <p>{#each part.bits as bit}{#if bit.code}<code>{bit.text}</code>{:else}{bit.text}{/if}{/each}</p>
  {/if}
{/each}

<style>
  p {
    white-space: pre-wrap;
    margin: 0 0 0.6rem;
  }
  pre {
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: var(--radius-sm);
    padding: 0.6rem 0.75rem;
    overflow-x: auto;
    font-size: 0.85rem;
    margin: 0 0 0.6rem;
  }
  code,
  pre {
    font-family: var(--font-num);
  }
  code {
    font-size: 0.9em;
  }
</style>
