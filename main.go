package main

import (
	"encoding/json"
	"fmt"
	"math/rand"
	"net/http"

	chi "github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"
)

func main() {
	r := chi.NewRouter()
	fmt.Println("Sample application is starting...")

	r.Use(middleware.Logger)
	
	r.Get("/", HandleHomePage)
	r.Get("/job", HandlerToAddJob)

	fmt.Println("Application started at port 3000.")
	http.ListenAndServe(":3000", r)
}

func HandlerToAddJob(w http.ResponseWriter, r *http.Request){
	fmt.Println("Requested to get the job in DB")
	data := map[string]any{
		"status": "success",
		"message": fmt.Sprintf("job created and this is the jobId : %v", rand.Intn(1000000)),
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(http.StatusOK)
	json.NewEncoder(w).Encode(data)
}

func HandleHomePage(w http.ResponseWriter, r *http.Request){
	fmt.Println("Hitting endpoint for Home.")
	w.Write([]byte("Return contents for home page."))
}