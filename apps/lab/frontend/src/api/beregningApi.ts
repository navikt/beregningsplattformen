import type { BeregningRequest } from "../types/BeregningRequest";
import {
	type BeregningResponse,
	beregningResponseSchema,
} from "../types/BeregningResponse";
import {
	ApiKallFeil,
	hentApiFeilmelding,
	postApiData,
} from "./config/apiConfig";
import { problemSchema } from "./problemSchema";

export async function postBeregn(
	request: BeregningRequest,
	signal?: AbortSignal,
): Promise<BeregningResponse> {
	const data = await postApiData<BeregningRequest, unknown>(
		"/api/v1",
		"/beregn",
		request,
		{ signal, responseType: "json" },
	);
	return beregningResponseSchema.parse(data);
}

export function hentBeregningsfeilmelding(feil: unknown): string | null {
	return (
		hentBeregningsdetalj(feil) ??
		hentApiFeilmelding(feil, "Kunne ikke fullføre beregningen. Prøv igjen.")
	);
}

function hentBeregningsdetalj(feil: unknown): string | undefined {
	const apiFeil = feil instanceof ApiKallFeil ? feil.apiFeil : undefined;

	if (apiFeil?.type !== "httpFeil") return;
	if (apiFeil.status !== 400 && apiFeil.status !== 409) return;

	const problem = problemSchema.safeParse(apiFeil.data);
	if (!problem.success) return;

	const { detail } = problem.data;
	return detail.trim() ? detail : undefined;
}
