import axios, { type AxiosRequestConfig } from "axios";

export const api = axios.create({
	baseURL: "/api/v1",
	timeout: 30_000,
	headers: {
		Pragma: "no-cache",
		"Cache-Control": "no-cache",
	},
});

api.interceptors.response.use(undefined, (feil: unknown) => {
	throw new ApiKallFeil(feil);
});

export async function hentApiData<TSvar>(baseUrl: string, url: string) {
	const { data } = await api.get<TSvar>(url, { baseURL: baseUrl });
	return data;
}

export async function postApiData<TInnhold, TSvar>(
	baseUrl: string,
	url: string,
	body?: TInnhold,
	requestConfig?: AxiosRequestConfig<TInnhold>,
) {
	const { data } = await api.post<TSvar>(url, body, {
		baseURL: baseUrl,
		...requestConfig,
	});
	return data;
}

type ApiFeil =
	| { type: "avbrutt" }
	| { type: "ikkeInnlogget" }
	| { type: "ingenTilgang" }
	| { type: "httpFeil"; status: number; data: unknown }
	| { type: "tidsavbrudd" }
	| { type: "nettverksfeil" }
	| { type: "ukjent" };

export class ApiKallFeil extends Error {
	readonly apiFeil: ApiFeil;

	constructor(årsak: unknown) {
		super("API-kallet mislyktes.", { cause: årsak });
		this.name = "ApiKallFeil";
		this.apiFeil = klassifiserApiFeil(årsak);
	}
}

export function hentApiFeilmelding(
	feil: unknown,
	standardmelding = "Kunne ikke fullføre forespørselen. Prøv igjen.",
): string | null {
	if (!(feil instanceof ApiKallFeil)) return standardmelding;

	switch (feil.apiFeil.type) {
		case "avbrutt":
			return null;
		case "ikkeInnlogget":
			return "Logg inn på nytt og prøv igjen.";
		case "ingenTilgang":
			return "Du har ikke tilgang til å utføre handlingen.";
		case "tidsavbrudd":
			return "Tjenesten svarte ikke innen fristen. Prøv igjen.";
		case "nettverksfeil":
			return "Kunne ikke koble til tjenesten. Prøv igjen.";
		case "httpFeil":
		case "ukjent":
			return standardmelding;
	}
}

function klassifiserApiFeil(feil: unknown): ApiFeil {
	if (axios.isCancel(feil)) return { type: "avbrutt" };
	if (!axios.isAxiosError<unknown>(feil)) return { type: "ukjent" };

	if (feil.response) {
		const { status, data } = feil.response;
		if (status === 401) return { type: "ikkeInnlogget" };
		if (status === 403) return { type: "ingenTilgang" };
		return { type: "httpFeil", status, data };
	}
	if (feil.code === "ECONNABORTED" || feil.code === "ETIMEDOUT") {
		return { type: "tidsavbrudd" };
	}
	if (feil.request || feil.code === "ERR_NETWORK") {
		return { type: "nettverksfeil" };
	}
	return { type: "ukjent" };
}
