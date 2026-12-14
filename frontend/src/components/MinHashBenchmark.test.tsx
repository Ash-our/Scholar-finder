import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import catalogue from "../../../data/catalogue-manifest.json";
import benchmark from "../data/minhash-catalogue.json";
import { MinHashBenchmark } from "./MinHashBenchmark";

afterEach(cleanup);

const { exact, minhash } = benchmark;
const saved = {
  engine: "saved-catalogue",
  computed_at: catalogue.snapshot_at,
  catalogue_size: catalogue.records,
};
const local = {
  engine: "Spark",
  computed_at: "2026-12-12T10:00:00Z",
  near_duplicate_pairs: 12,
  lsh_parameters: minhash,
};

function values() {
  return screen
    .getAllByRole("definition")
    .slice(0, 4)
    .map((el) => el.textContent);
}

it("compares two measurements on the same real catalogue and threshold", () => {
  expect(benchmark.snapshot_sha256).toBe(catalogue.sha256);
  for (const result of [exact, minhash]) {
    expect(result).toMatchObject({
      generated: false,
      records: catalogue.records,
      similarity_threshold: 0.65,
    });
  }
  expect(minhash.true_positives + minhash.false_positives).toBe(minhash.pairs);
  expect(minhash.true_positives + minhash.false_negatives).toBe(exact.pairs);
});

it("shows only the fixed settings and measured comparison for the saved catalogue", () => {
  render(<MinHashBenchmark data={saved} />);
  expect(values()).toEqual([String(minhash.records), "8", "0.65", "17"]);
  expect(screen.queryByRole("combobox")).toBeNull();
  expect(screen.queryByRole("button")).toBeNull();
  expect(screen.getAllByRole("figure")).toHaveLength(2);
  expect(screen.getAllByRole("definition")[4]).toHaveTextContent(
    String(minhash.pairs),
  );
});

it("does not carry a measurement to another catalogue of the same size", () => {
  render(
    <MinHashBenchmark data={{ ...saved, computed_at: local.computed_at }} />,
  );
  expect(screen.queryByRole("figure")).toBeNull();
});

it("uses Spark's actual input and parameters, including a zero count", () => {
  const settings = {
    records: 0,
    num_hash_tables: 12,
    similarity_threshold: 0.7,
    seed: 3,
  };
  render(
    <MinHashBenchmark
      data={{ ...local, lsh_parameters: settings, near_duplicate_pairs: 0 }}
    />,
  );
  expect(values()).toEqual(["0", "12", "0.7", "3"]);
  expect(screen.queryByRole("figure")).toBeNull();
});

it("labels saved measurements separately and hides them when local settings change", () => {
  const { rerender } = render(<MinHashBenchmark data={local} />);
  expect(screen.getByText(/آخر تحليل محلي/)).toHaveTextContent("12");
  expect(screen.getByText(/تجربة محفوظة/)).toBeInTheDocument();
  for (const change of [
    { records: 330 },
    { num_hash_tables: 4 },
    { similarity_threshold: 0.8 },
    { seed: 9 },
  ]) {
    rerender(
      <MinHashBenchmark
        data={{ ...local, lsh_parameters: { ...minhash, ...change } }}
      />,
    );
    expect(screen.queryByRole("figure")).toBeNull();
  }
  rerender(<MinHashBenchmark data={{ ...local, lsh_parameters: undefined }} />);
  expect(screen.queryByRole("region")).toBeNull();
});
